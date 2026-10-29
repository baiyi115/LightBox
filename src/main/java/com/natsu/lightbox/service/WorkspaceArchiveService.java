package com.natsu.lightbox.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.common.*;
import com.natsu.lightbox.common.exception.BusinessException;
import com.natsu.lightbox.dto.*;
import com.natsu.lightbox.entity.*;
import com.natsu.lightbox.mapper.*;
import com.natsu.lightbox.security.SecurityUtils;
import com.natsu.lightbox.service.demo.*;
import com.natsu.lightbox.service.storage.ResourceManifestStore;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;
import java.util.zip.*;

@Service
@RequiredArgsConstructor
public class WorkspaceArchiveService {
    private static final int MAX_BYTES = 32 * 1024 * 1024;
    private final NoteMapper notes;
    private final FolderMapper folders;
    private final TagMapper tags;
    private final NoteTagMapper noteTags;
    private final NoteService noteService;
    private final FolderService folderService;
    private final TagService tagService;
    private final ImageService images;
    private final ResourceManifestStore manifests;
    private final DemoAccessPolicy policy;
    private final ObjectMapper json;

    public record Folder(String key, String name, String parentKey, int sortOrder) {}

    public record Tag(String key, String name, String color) {}

    public record Note(
            String key,
            String title,
            String contentMd,
            String folderKey,
            String parentKey,
            int sortOrder,
            boolean pinned,
            List<String> tagKeys) {}

    public record Archive(
            int archiveVersion,
            List<Folder> folders,
            List<Tag> tags,
            List<Note> notes,
            Map<String, String> assets) {}

    public record ImportResult(
            Map<String, Long> notes, int folders, int images, List<String> warnings) {}

    private static BusinessException invalid(String message) {
        return new BusinessException(ResultCode.BAD_REQUEST, message);
    }

    private static String key(Long id) {
        return id == null ? null : id.toString();
    }

    @Transactional(readOnly = true)
    public byte[] exportWorkspace() {
        Long user = SecurityUtils.getCurrentUserId();
        var sourceNotes =
                notes.selectList(
                        new LambdaQueryWrapper<NoteEntity>()
                                .eq(NoteEntity::getUserId, user)
                                .isNull(NoteEntity::getDeletedAt)
                                .orderByAsc(NoteEntity::getId)
                                .last("LIMIT 501"));
        var sourceFolders =
                folders.selectList(
                        new LambdaQueryWrapper<FolderEntity>()
                                .eq(FolderEntity::getUserId, user)
                                .last("LIMIT 501"));
        var sourceTags =
                tags.selectList(
                        new LambdaQueryWrapper<TagEntity>()
                                .eq(TagEntity::getUserId, user)
                                .last("LIMIT 501"));
        if (sourceNotes.size() > 500 || sourceFolders.size() > 500 || sourceTags.size() > 500)
            throw invalid("单次导出最多 500 篇笔记、目录和标签");
        Map<Long, List<String>> tagMap = new HashMap<>();
        if (!sourceNotes.isEmpty()) {
            var links =
                    noteTags.selectList(
                            new LambdaQueryWrapper<NoteTagEntity>()
                                    .in(
                                            NoteTagEntity::getNoteId,
                                            sourceNotes.stream().map(NoteEntity::getId).toList()));
            for (var link : links)
                tagMap.computeIfAbsent(link.getNoteId(), id -> new ArrayList<>())
                        .add(key(link.getTagId()));
        }
        Set<Long> exportedIds = sourceNotes.stream().map(NoteEntity::getId).collect(java.util.stream.Collectors.toSet());
        var exportedNotes =
                sourceNotes.stream()
                        .map(
                                n ->
                                        new Note(
                                                key(n.getId()),
                                                n.getTitle(),
                                                n.getContentMd(),
                                                key(n.getFolderId()),
                                                exportedIds.contains(n.getParentId()) ? key(n.getParentId()) : null,
                                                n.getSortOrder() == null ? 0 : n.getSortOrder(),
                                                Boolean.TRUE.equals(n.getPinned()),
                                                tagMap.getOrDefault(n.getId(), List.of())))
                        .toList();
        Map<String, String> assets = new LinkedHashMap<>();
        Map<String, byte[]> contents = new LinkedHashMap<>();
        int total = 0;
        try {
            for (var note : exportedNotes) {
                byte[] text = note.contentMd().getBytes(StandardCharsets.UTF_8);
                total += text.length;
                contents.put("notes/" + note.key() + ".md", text);
                for (String image : images.extractImageObjectKeys(note.contentMd())) {
                    if (!image.startsWith(images.imagePrefix() + "/" + user + "/")
                            || assets.containsKey(image)) continue;
                    var stored = images.openPublicImage(image);
                    byte[] bytes;
                    try (InputStream input = stored.inputStream()) {
                        if (stored.contentLength() > MAX_BYTES - total)
                            throw invalid("导出内容超过 32MB，请分批整理数据");
                        bytes = readBounded(input, MAX_BYTES - total);
                    }
                    total += bytes.length;
                    String name =
                            "assets/"
                                    + assets.size()
                                    + "-"
                                    + image.substring(image.lastIndexOf('/') + 1);
                    assets.put(image, name);
                    contents.put(name, bytes);
                }
                if (total > MAX_BYTES / 2) throw invalid("导出内容超过安全大小限制");
            }
            Archive archive =
                    new Archive(
                            1,
                            sourceFolders.stream()
                                    .map(
                                            f ->
                                                    new Folder(
                                                            key(f.getId()),
                                                            f.getName(),
                                                            key(f.getParentId()),
                                                            f.getSortOrder() == null
                                                                    ? 0
                                                                    : f.getSortOrder()))
                                    .toList(),
                            sourceTags.stream()
                                    .map(t -> new Tag(key(t.getId()), t.getName(), t.getColor()))
                                    .toList(),
                            exportedNotes,
                            assets);
            byte[] manifest = json.writeValueAsBytes(archive);
            if (total + manifest.length > MAX_BYTES) throw invalid("导出内容超过 32MB");
            contents.put("manifest.json", manifest);
            var output = new ByteArrayOutputStream();
            try (var zip = new ZipOutputStream(output, StandardCharsets.UTF_8)) {
                for (var entry : contents.entrySet()) {
                    zip.putNextEntry(new ZipEntry(entry.getKey()));
                    zip.write(entry.getValue());
                    zip.closeEntry();
                }
            }
            return output.toByteArray();
        } catch (IOException ex) {
            throw new IllegalStateException("工作区导出失败", ex);
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public ImportResult importWorkspace(MultipartFile file) {
        policy.require(DemoCapability.NOTE_EDIT);
        policy.require(DemoCapability.FOLDER_MANAGE);
        policy.require(DemoCapability.TAG_MANAGE);
        policy.require(DemoCapability.IMAGE_UPLOAD);
        if (file == null || file.isEmpty() || file.getSize() > MAX_BYTES)
            throw invalid("请选择不超过 32MB 的 Markdown 或 ZIP 文件");
        String name = Objects.toString(file.getOriginalFilename(), "");
        Map<String, byte[]> entries = new LinkedHashMap<>();
        try {
            if (name.toLowerCase(Locale.ROOT).endsWith(".zip")) {
                int total = 0, entryCount = 0;
                try (var zip = new ZipInputStream(file.getInputStream(), StandardCharsets.UTF_8)) {
                    ZipEntry entry;
                    while ((entry = zip.getNextEntry()) != null) {
                        if (++entryCount > 1501) throw invalid("ZIP 条目过多");
                        validatePath(entry.getName());
                        if (entry.isDirectory()) continue;
                        if (entries.size() >= 1001 || entries.containsKey(entry.getName()))
                            throw invalid("ZIP 条目过多或重名");
                        byte[] content = readBounded(zip, MAX_BYTES - total);
                        total += content.length;
                        entries.put(entry.getName(), content);
                    }
                }
            } else if (name.toLowerCase(Locale.ROOT).endsWith(".md")) {
                try (InputStream input = file.getInputStream()) {
                    entries.put(
                            Path.of(name.replace("\\", "/")).getFileName().toString(),
                            readBounded(input, MAX_BYTES));
                }
            } else throw invalid("仅支持 .md 和 .zip");
            Archive archive =
                    entries.containsKey("manifest.json")
                            ? json.readValue(entries.get("manifest.json"), Archive.class)
                            : markdownArchive(entries);
            validate(archive);
            String generation = UUID.randomUUID().toString();
            Map<String, MultipartFile> assetFiles = new LinkedHashMap<>();
            Map<String, String> replacement = new LinkedHashMap<>();
            for (var asset : archive.assets().entrySet()) {
                validatePath(asset.getValue());
                byte[] bytes = entries.get(asset.getValue());
                if (bytes == null) throw invalid("缺少图片：" + asset.getValue());
                String contentType =
                        java.net.URLConnection.guessContentTypeFromName(asset.getValue());
                var image = new BytesFile(asset.getValue(), contentType, bytes);
                String target = images.plannedArchiveKey(image, generation);
                assetFiles.put(asset.getKey(), image);
                replacement.put(asset.getKey(), target);
            }
            var manifest =
                    replacement.isEmpty()
                            ? null
                            : manifests.stage(
                                    SecurityUtils.getCurrentUserId(), replacement.values());
            for (var asset : assetFiles.entrySet())
                images.uploadNoteImage(asset.getValue(), generation);
            Map<String, Long> folderIds = new LinkedHashMap<>();
            List<Folder> remaining = new ArrayList<>(archive.folders());
            while (!remaining.isEmpty()) {
                int before = remaining.size();
                for (var iterator = remaining.iterator(); iterator.hasNext(); ) {
                    Folder folder = iterator.next();
                    if (folder.parentKey() != null && !folderIds.containsKey(folder.parentKey()))
                        continue;
                    var request = new CreateFolderRequest();
                    request.setName(folder.name());
                    request.setParentId(folderIds.get(folder.parentKey()));
                    request.setSortOrder(folder.sortOrder());
                    folderIds.put(folder.key(), folderService.createFolder(request));
                    iterator.remove();
                }
                if (remaining.size() == before) throw invalid("目录引用缺失或存在循环");
            }
            Map<String, Long> tagIds = new LinkedHashMap<>();
            Map<String, Long> existingTags = new HashMap<>();
            for (var tag : tagService.listTags()) existingTags.put(tag.getName(), tag.getId());
            for (var tag : archive.tags()) {
                Long id = existingTags.get(tag.name());
                if (id == null) {
                    var request = new CreateTagRequest();
                    request.setName(tag.name());
                    request.setColor(tag.color());
                    id = tagService.createTag(request);
                    existingTags.put(tag.name(), id);
                }
                tagIds.put(tag.key(), id);
            }
            Map<String, Long> noteIds = new LinkedHashMap<>();
            List<Note> pending = new ArrayList<>(archive.notes());
            while (!pending.isEmpty()) {
                int before = pending.size();
                for (var iterator = pending.iterator(); iterator.hasNext(); ) {
                    Note note = iterator.next();
                    if (note.parentKey() != null && !noteIds.containsKey(note.parentKey()))
                        continue;
                    String content = note.contentMd();
                    for (var asset : replacement.entrySet())
                        content = content.replace(asset.getKey(), asset.getValue());
                    var request = new CreateNoteRequest();
                    request.setTitle(note.title());
                    request.setContentMd(content);
                    request.setFolderId(folderIds.get(note.folderKey()));
                    request.setParentId(noteIds.get(note.parentKey()));
                    request.setPinned(note.pinned());
                    request.setSortOrder(note.sortOrder());
                    request.setTagIds(note.tagKeys().stream().map(tagIds::get).toList());
                    noteIds.put(note.key(), noteService.createNote(request));
                    iterator.remove();
                }
                if (pending.size() == before) throw invalid("笔记引用缺失或存在循环");
            }
            for (Note note : archive.notes()) {
                String content = note.contentMd();
                for (var asset : replacement.entrySet())
                    content = content.replace(asset.getKey(), asset.getValue());
                String remapped = remapNoteLinks(content, noteIds);
                if (content.equals(remapped)) continue;
                var current = noteService.getFreshNoteDetail(noteIds.get(note.key()));
                var update = new UpdateNoteRequest();
                update.setTitle(note.title());
                update.setContentMd(remapped);
                update.setExpectedVersion(current.getVersion());
                update.setFolderId(folderIds.get(note.folderKey()));
                update.setParentId(noteIds.get(note.parentKey()));
                update.setPinned(note.pinned());
                update.setSortOrder(note.sortOrder());
                update.setTagIds(note.tagKeys().stream().map(tagIds::get).toList());
                noteService.updateNote(noteIds.get(note.key()), update);
            }
            if (manifest != null) manifests.activate(manifest);
            return new ImportResult(
                    noteIds,
                    folderIds.size(),
                    replacement.size(),
                    !entries.containsKey("manifest.json")
                                    && entries.keySet().stream()
                                            .anyMatch(
                                                    path ->
                                                            !path.toLowerCase(Locale.ROOT)
                                                                    .endsWith(".md"))
                            ? List.of("普通 Markdown ZIP 仅导入文本与目录；图片往返请使用 LightBox 导出的工作区 ZIP")
                            : List.of());
        } catch (IOException ex) {
            throw invalid("无法读取导入文件或格式不正确");
        }
    }

    static String remapNoteLinks(String content, Map<String, Long> ids) {
        var matcher =
                java.util.regex.Pattern.compile("(?<=[(\"'])/notes/([0-9]+)(?=[)#?\"'])")
                        .matcher(content);
        return matcher.replaceAll(
                match -> {
                    Long target = ids.get(match.group(1));
                    return java.util.regex.Matcher.quoteReplacement(
                            target == null ? match.group() : "/notes/" + target);
                });
    }

    private Archive markdownArchive(Map<String, byte[]> entries) {
        List<Note> imported = new ArrayList<>();
        Map<String, Folder> directories = new LinkedHashMap<>();
        for (var entry : entries.entrySet()) {
            if (!entry.getKey().toLowerCase(Locale.ROOT).endsWith(".md")) continue;
            String[] parts = entry.getKey().split("/");
            String parent = null;
            for (int i = 0; i < parts.length - 1; i++) {
                String path = (parent == null ? "" : parent + "/") + parts[i];
                directories.putIfAbsent(path, new Folder(path, parts[i], parent, 0));
                parent = path;
            }
            String title = parts[parts.length - 1].replaceFirst("(?i)\\.md$", "");
            imported.add(
                    new Note(
                            entry.getKey(),
                            title,
                            new String(entry.getValue(), StandardCharsets.UTF_8),
                            parent,
                            null,
                            0,
                            false,
                            List.of()));
        }
        if (imported.isEmpty()) throw invalid("ZIP 中没有 Markdown 笔记");
        return new Archive(1, new ArrayList<>(directories.values()), List.of(), imported, Map.of());
    }

    private void validate(Archive archive) {
        if (archive == null
                || archive.archiveVersion() != 1
                || archive.notes() == null
                || archive.folders() == null
                || archive.tags() == null
                || archive.assets() == null) throw invalid("不支持的归档格式");
        if (archive.notes().size() > 500
                || archive.folders().size() > 500
                || archive.tags().size() > 500
                || archive.assets().size() > 500) throw invalid("归档对象过多");
        Set<String> folders = new HashSet<>(), tags = new HashSet<>(), notes = new HashSet<>();
        for (var f : archive.folders()) {
            if (f == null
                    || f.key() == null
                    || !folders.add(f.key())
                    || f.name() == null
                    || f.name().isBlank()
                    || f.name().length() > 64) throw invalid("目录名称或标识无效");
        }
        for (var t : archive.tags()) {
            if (t == null
                    || t.key() == null
                    || !tags.add(t.key())
                    || t.name() == null
                    || t.name().isBlank()
                    || t.name().length() > 64) throw invalid("标签名称或标识无效");
        }
        for (var n : archive.notes()) {
            if (n == null
                    || n.key() == null
                    || !notes.add(n.key())
                    || n.title() == null
                    || n.title().isBlank()
                    || n.title().length() > 255
                    || n.contentMd() == null
                    || n.tagKeys() == null) throw invalid("笔记格式无效");
            if (n.contentMd().length() > 2_000_000) throw invalid("单篇笔记过大");
            if (n.folderKey() != null && !folders.contains(n.folderKey())) throw invalid("目录映射缺失");
            if (!tags.containsAll(n.tagKeys())) throw invalid("标签映射缺失");
        }
        for (var f : archive.folders())
            if (f.parentKey() != null && !folders.contains(f.parentKey())) throw invalid("父目录缺失");
        for (var n : archive.notes())
            if (n.parentKey() != null && !notes.contains(n.parentKey())) throw invalid("父笔记缺失");
        validateHierarchy(
                archive.folders().stream()
                        .collect(
                                java.util.stream.Collectors.toMap(
                                        Folder::key, f -> Objects.toString(f.parentKey(), ""))));
        validateHierarchy(
                archive.notes().stream()
                        .collect(
                                java.util.stream.Collectors.toMap(
                                        Note::key, n -> Objects.toString(n.parentKey(), ""))));
        for (String source : archive.assets().keySet())
            if (source == null
                    || !source.startsWith(images.imagePrefix() + "/")
                    || source.contains("..")
                    || source.contains("\\")) throw invalid("资源映射无效");
    }

    private static void validateHierarchy(Map<String, String> parents) {
        for (String key : parents.keySet()) {
            Set<String> visited = new HashSet<>();
            for (String current = key;
                    current != null && !current.isEmpty();
                    current = parents.get(current)) {
                if (!visited.add(current)) throw invalid("父级引用存在循环");
            }
        }
    }

    static void validatePath(String name) {
        if (name == null
                || name.isBlank()
                || name.length() > 1024
                || name.chars().anyMatch(c -> c < 32)
                || name.startsWith("/")
                || name.contains("\\")
                || name.contains(":")
                || Arrays.asList(name.split("/")).contains("..")) throw invalid("ZIP 路径不安全");
    }

    static byte[] readBounded(InputStream input, int limit) throws IOException {
        var output = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int count;
        while ((count = input.read(buffer)) != -1) {
            if (output.size() + count > limit) throw invalid("解压内容超过 32MB 限制");
            output.write(buffer, 0, count);
        }
        return output.toByteArray();
    }

    private record BytesFile(String filename, String contentType, byte[] bytes)
            implements MultipartFile {
        public String getName() {
            return "file";
        }

        public String getOriginalFilename() {
            return filename;
        }

        public String getContentType() {
            return contentType;
        }

        public boolean isEmpty() {
            return bytes.length == 0;
        }

        public long getSize() {
            return bytes.length;
        }

        public byte[] getBytes() {
            return bytes;
        }

        public InputStream getInputStream() {
            return new ByteArrayInputStream(bytes);
        }

        public void transferTo(File destination) throws IOException {
            java.nio.file.Files.write(destination.toPath(), bytes);
        }
    }
}
