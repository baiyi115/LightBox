import { defineStore } from 'pinia'
import { computed, ref } from 'vue'
import { getToken } from '@/api/http'
import type { NoteDetail, NoteShareResponse, NoteSummary, NoteTreeNode, PageResponse, TagResponse } from '@/types/api'
import {
  createNote as createNoteApi,
  deleteNote as deleteNoteApi,
  getNoteDetail,
  listNoteTree,
  listNotes,
  listTrash,
  moveNote as moveNoteApi,
  patchNoteMeta,
  purgeNote as purgeNoteApi,
  restoreNote as restoreNoteApi,
  updateNote as updateNoteApi,
} from '@/api/note'
import {
  disableNoteShare as disableNoteShareApi,
  enableNoteShare as enableNoteShareApi,
} from '@/api/share'
import { listTags } from '@/api/tag'

const DEFAULT_NOTE_TITLE = '未命名笔记'
const DEFAULT_NOTE_CONTENT = ''

/** Server-side upper bound for one list page (`NoteQueryRequest` @Max(100)). */
const MAX_LIST_PAGE_SIZE = 100

/**
 * Loads the first `size` notes of the current filter as one window. The list is
 * refreshed as a window ("everything the user has paged through") so a pin,
 * move or delete cannot truncate an appended list. Once the window has grown
 * past the server's per-request cap, ask for aligned pages of 100 and stitch
 * them together; sending one oversized request is rejected with 400 and the
 * catch branch would then empty the list.
 */
async function fetchListWindow(
  size: number,
  load: (pageNum: number, pageSize: number) => Promise<PageResponse<NoteSummary>>,
): Promise<PageResponse<NoteSummary>> {
  if (size <= MAX_LIST_PAGE_SIZE) {
    return load(1, size)
  }
  const pages = Math.ceil(size / MAX_LIST_PAGE_SIZE)
  const responses = await Promise.all(
    Array.from({ length: pages }, (_, index) => load(index + 1, MAX_LIST_PAGE_SIZE)),
  )
  return {
    pageNum: 1,
    pageSize: size,
    total: responses[0]?.total ?? 0,
    records: responses.flatMap((page) => page.records).slice(0, size),
  }
}

export type WorkspaceSurface = 'notes' | 'trash'

interface LoadOptions {
  activate?: boolean
}

// v2 carries the tag list alongside the tree; the old key is abandoned rather
// than migrated, because a cached ETag would keep a fresh client on 304s with
// no tags in the body.
const TREE_CACHE_KEY = 'lightbox_tree_cache_v2'

interface TreeCacheEntry {
  token: string
  etag: string | null
  tree: NoteTreeNode[]
  tags: TagResponse[]
}

/**
 * The page tree is the largest response on the workspace load path (one row per
 * note). Keeping the last copy in sessionStorage lets a reload paint the sidebar
 * before the network answers; the revalidation that follows is usually a 304.
 * Tags are stored with it: they arrive in the same body, so caching only the
 * tree would paint a sidebar with no tags until the network answers.
 * The entry is tied to the access token, so a different account in the same tab
 * can never hydrate someone else's workspace.
 */
function readTreeCache(): TreeCacheEntry | null {
  try {
    const token = getToken()
    const raw = sessionStorage.getItem(TREE_CACHE_KEY)
    if (!token || !raw) return null
    const entry = JSON.parse(raw) as TreeCacheEntry
    if (entry.token !== token || !Array.isArray(entry.tree)) return null
    return { ...entry, tags: Array.isArray(entry.tags) ? entry.tags : [] }
  } catch {
    return null
  }
}

function writeTreeCache(etag: string | null, tree: NoteTreeNode[], tags: TagResponse[]) {
  const token = getToken()
  if (!token) return
  try {
    sessionStorage.setItem(TREE_CACHE_KEY, JSON.stringify({ token, etag, tree, tags } satisfies TreeCacheEntry))
  } catch {
    // Storage full or disabled: the cache is an optimization only.
  }
}

export const useWorkspaceStore = defineStore('workspace', () => {
  const cachedTree = readTreeCache()
  const tags = ref<TagResponse[]>(cachedTree?.tags ?? [])
  // Paint the previous tree immediately on reload; loadNoteTree revalidates it.
  const noteTree = ref<NoteTreeNode[]>(cachedTree?.tree ?? [])

  const notes = ref<NoteSummary[]>([])
  const noteTotal = ref(0)
  /** Pages currently loaded, not the page being viewed: the list is one window. */
  const pageNum = ref(1)
  const pageSize = ref(50)
  const notesLoading = ref(false)
  const notesHasMore = computed(() => notes.value.length < noteTotal.value)

  const trashNotes = ref<NoteSummary[]>([])
  const trashTotal = ref(0)
  const trashPageNum = ref(1)
  const trashPageSize = ref(30)
  const trashLoading = ref(false)
  const trashHasMore = computed(() => trashNotes.value.length < trashTotal.value)

  const activeSurface = ref<WorkspaceSurface>('notes')
  const activeTagId = ref<number | null>(null)

  const activeNoteId = ref<number | null>(null)
  const activeNote = ref<NoteDetail | null>(null)
  const activeShare = ref<NoteShareResponse | null>(null)
  const noteLoading = ref(false)
  const shareLoading = ref(false)
  const treeLoading = ref(false)
  const loadError = ref<string | null>(null)
  let noteRequestSeq = 0
  let shareRequestSeq = 0
  let notesListSeq = 0
  let trashListSeq = 0
  /** Last tree version seen; sent back as If-None-Match so an unchanged tree is a 304. */
  let noteTreeEtag: string | null = cachedTree?.etag ?? null

  async function loadTags() {
    try {
      tags.value = await listTags()
      clearLoadError()
    } catch (error) {
      rememberLoadError(error, '标签加载失败')
      tags.value = []
    }
  }

  async function loadNoteTree() {
    treeLoading.value = true
    try {
      const result = await listNoteTree(noteTreeEtag)
      if (!result.notModified) {
        noteTree.value = result.tree ?? []
        tags.value = result.tags ?? []
        noteTreeEtag = result.etag
        writeTreeCache(noteTreeEtag, noteTree.value, tags.value)
      }
      clearLoadError()
    } catch (error) {
      rememberLoadError(error, '页面树加载失败')
    } finally {
      treeLoading.value = false
    }
  }

  async function loadNotes(reset = true, options: LoadOptions = {}) {
    if (reset) {
      pageNum.value = 1
    }
    if (options.activate ?? true) {
      activeSurface.value = 'notes'
    }
    const seq = ++notesListSeq
    notesLoading.value = true
    try {
      // The whole window the user has paged through, not "page N": asking for a
      // single page would truncate an already appended list on every refresh
      // (pin toggle, rename...), which looked like notes disappearing.
      const page: PageResponse<NoteSummary> = await fetchListWindow(
        pageSize.value * pageNum.value,
        (targetPage, targetSize) =>
          listNotes({
            pageNum: targetPage,
            pageSize: targetSize,
            tagId: activeTagId.value ?? undefined,
          }),
      )
      if (seq === notesListSeq) {
        notes.value = page.records
        noteTotal.value = page.total
        clearLoadError()
      }
    } catch (error) {
      if (seq === notesListSeq) {
        rememberLoadError(error, '笔记列表加载失败')
        notes.value = []
        noteTotal.value = 0
      }
    } finally {
      if (seq === notesListSeq) {
        notesLoading.value = false
      }
    }
  }

  /** Appends the next page; a full re-fetch would grow with every page turn. */
  async function loadMoreNotes() {
    if (notesLoading.value || notes.value.length >= noteTotal.value) return
    const seq = ++notesListSeq
    notesLoading.value = true
    try {
      const page = await listNotes({
        pageNum: pageNum.value + 1,
        pageSize: pageSize.value,
        tagId: activeTagId.value ?? undefined,
      })
      if (seq !== notesListSeq) return
      const seen = new Set(notes.value.map((note) => note.id))
      notes.value = [...notes.value, ...page.records.filter((note) => !seen.has(note.id))]
      noteTotal.value = page.total
      pageNum.value += 1
      clearLoadError()
    } catch (error) {
      if (seq === notesListSeq) rememberLoadError(error, '笔记列表加载失败')
    } finally {
      if (seq === notesListSeq) notesLoading.value = false
    }
  }

  async function loadTrash(reset = true, options: LoadOptions = {}) {
    if (reset) {
      trashPageNum.value = 1
    }
    if (options.activate ?? true) {
      // Trash is an overlay on the workspace: switching surface must not close the
      // note the user is editing, or the editor (and the URL) lose their context.
      activeSurface.value = 'trash'
    }
    const seq = ++trashListSeq
    trashLoading.value = true
    try {
      const page = await fetchListWindow(trashPageSize.value * trashPageNum.value, (targetPage, targetSize) =>
        listTrash({ pageNum: targetPage, pageSize: targetSize }),
      )
      if (seq === trashListSeq) {
        trashNotes.value = page.records
        trashTotal.value = page.total
        clearLoadError()
      }
    } catch (error) {
      if (seq === trashListSeq) {
        rememberLoadError(error, '回收站加载失败')
        trashNotes.value = []
        trashTotal.value = 0
      }
    } finally {
      if (seq === trashListSeq) {
        trashLoading.value = false
      }
    }
  }

  async function loadMoreTrash() {
    if (trashLoading.value || trashNotes.value.length >= trashTotal.value) return
    const seq = ++trashListSeq
    trashLoading.value = true
    try {
      const page = await listTrash({
        pageNum: trashPageNum.value + 1,
        pageSize: trashPageSize.value,
      })
      if (seq !== trashListSeq) return
      const seen = new Set(trashNotes.value.map((note) => note.id))
      trashNotes.value = [...trashNotes.value, ...page.records.filter((note) => !seen.has(note.id))]
      trashTotal.value = page.total
      trashPageNum.value += 1
      clearLoadError()
    } catch (error) {
      if (seq === trashListSeq) rememberLoadError(error, '回收站加载失败')
    } finally {
      if (seq === trashListSeq) trashLoading.value = false
    }
  }

  async function init() {
    // Two requests, not three: the tree carries the tag list.
    await Promise.allSettled([loadNoteTree(), loadNotes(true)])
  }

  async function refreshAll() {
    await Promise.allSettled([loadNoteTree(), loadNotes(false, { activate: false })])
  }

  async function openNote(noteId: number) {
    const requestSeq = ++noteRequestSeq
    noteLoading.value = true
    try {
      const note = await getNoteDetail(noteId)
      if (requestSeq === noteRequestSeq) {
        activeSurface.value = 'notes'
        activeNoteId.value = noteId
        activeNote.value = note
        // The detail read already carries share state, so opening a note is a
        // single request. Bump the share sequence so a toggle still in flight
        // for the previous note cannot write into this one.
        shareRequestSeq++
        shareLoading.value = false
        activeShare.value = note.share ?? null
        clearLoadError()
      }
    } catch (error) {
      if (requestSeq === noteRequestSeq) {
        rememberLoadError(error, '笔记详情加载失败')
      }
      throw error
    } finally {
      if (requestSeq === noteRequestSeq) {
        noteLoading.value = false
      }
    }
  }

  function selectNote(noteId: number) {
    return openNote(noteId)
  }

  async function reloadActiveNote() {
    if (activeNoteId.value != null) {
      await openNote(activeNoteId.value)
    }
  }

  function closeNote() {
    activeNoteId.value = null
    activeNote.value = null
    activeShare.value = null
  }

  async function enableActiveShare(expiresAt?: string | null) {
    if (activeNoteId.value == null) {
      return null
    }

    const noteId = activeNoteId.value
    const requestSeq = ++shareRequestSeq
    shareLoading.value = true
    try {
      const share = await enableNoteShareApi(noteId, { expiresAt })
      if (requestSeq === shareRequestSeq && activeNoteId.value === noteId) {
        activeShare.value = share
      }
      return share
    } finally {
      if (requestSeq === shareRequestSeq) {
        shareLoading.value = false
      }
    }
  }

  async function disableActiveShare() {
    if (activeNoteId.value == null) {
      return null
    }

    const noteId = activeNoteId.value
    const requestSeq = ++shareRequestSeq
    shareLoading.value = true
    try {
      await disableNoteShareApi(noteId)
      const disabledShare: NoteShareResponse = {
        noteId,
        token: null,
        enabled: false,
        expiresAt: null,
        createdAt: null,
        updatedAt: null,
      }
      if (requestSeq === shareRequestSeq && activeNoteId.value === noteId) {
        activeShare.value = disabledShare
      }
      return disabledShare
    } finally {
      if (requestSeq === shareRequestSeq) {
        shareLoading.value = false
      }
    }
  }

  async function createNote(options: { parentId?: number | null } = {}) {
    const id = await createNoteApi({
      title: DEFAULT_NOTE_TITLE,
      contentMd: DEFAULT_NOTE_CONTENT,
      parentId: options.parentId ?? undefined,
    })
    await Promise.all([loadNotes(true), loadNoteTree()])
    await openNote(id)
    return id
  }

  function createChildNote(parentId: number) {
    return createNote({ parentId })
  }

  async function renameNote(noteId: number, nextTitle: string) {
    const title = nextTitle.trim()
    if (!title) return
    // The version must come from the server's committed state, not the local copy:
    // a stale expectedVersion would fail the CAS check, and a full PUT built from a
    // stale snapshot would revert content changed by another tab or session.
    const fresh = await getNoteDetail(noteId)
    const editingLocally = activeNote.value?.id === noteId
    const payload = {
      title,
      contentMd: (editingLocally ? activeNote.value?.contentMd : null) ?? fresh.contentMd ?? '',
      parentId: (editingLocally ? activeNote.value?.parentId : fresh.parentId) ?? null,
      sortOrder: (editingLocally ? activeNote.value?.sortOrder : fresh.sortOrder) ?? 0,
      expectedVersion: fresh.version,
    }
    const saved = await updateNoteApi(noteId, payload)
    touchNoteSummary(noteId, saved.title, saved.updatedAt, {
      version: saved.version,
      parentId: payload.parentId,
      sortOrder: payload.sortOrder,
    })
  }

  async function moveNoteToTrash(noteId: number) {
    await deleteNoteApi(noteId)
    if (activeNoteId.value === noteId) {
      closeNote()
    }
    await Promise.all([loadNotes(false), loadNoteTree()])
  }

  async function restoreFromTrash(noteId: number) {
    await restoreNoteApi(noteId)
    await Promise.all([loadTrash(false, { activate: false }), loadNotes(false, { activate: false }), loadNoteTree()])
  }

  async function purgeFromTrash(noteId: number) {
    await purgeNoteApi(noteId)
    await loadTrash(false)
  }

  function patchTreeTitle(nodes: NoteTreeNode[], noteId: number, title: string): boolean {
    for (const node of nodes) {
      if (node.id === noteId) {
        node.title = title
        return true
      }
      if (patchTreeTitle(node.children, noteId, title)) {
        return true
      }
    }
    return false
  }

  /**
   * Icon and cover are display metadata: the backend keeps them out of the
   * content version, and the local copies are patched in place so the tree and
   * the open page update without a reload.
   */
  async function updateNoteAppearance(noteId: number, patch: { icon?: string | null; cover?: string | null }) {
    await patchNoteMeta(noteId, patch)
    if (activeNote.value?.id === noteId) {
      activeNote.value = { ...activeNote.value, ...patch }
    }
    const summary = notes.value.find((item) => item.id === noteId)
    if (summary && patch.icon !== undefined) {
      summary.icon = patch.icon
    }
    if (patch.icon !== undefined) {
      patchTreeIcon(noteTree.value, noteId, patch.icon)
    }
  }

  function patchTreeIcon(nodes: NoteTreeNode[], noteId: number, icon: string | null | undefined): boolean {
    for (const node of nodes) {
      if (node.id === noteId) {
        node.icon = icon ?? null
        return true
      }
      if (patchTreeIcon(node.children, noteId, icon)) {
        return true
      }
    }
    return false
  }

  function touchNoteSummary(noteId: number, title: string, updatedAt?: string, detailPatch: Partial<NoteDetail> = {}) {
    const nextUpdatedAt = updatedAt ?? new Date().toISOString()
    const target = notes.value.find((n) => n.id === noteId)
    if (target) {
      target.title = title
      target.updatedAt = nextUpdatedAt
      if (detailPatch.parentId !== undefined) {
        target.parentId = detailPatch.parentId
      }
      if (detailPatch.sortOrder !== undefined) {
        target.sortOrder = detailPatch.sortOrder
      }
      if (detailPatch.pinned !== undefined) {
        target.pinned = detailPatch.pinned
      }
      if (detailPatch.tags !== undefined) {
        target.tags = detailPatch.tags
      }
    }
    if (activeNote.value?.id === noteId) {
      activeNote.value.title = title
      activeNote.value.updatedAt = nextUpdatedAt
      activeNote.value = {
        ...activeNote.value,
        ...detailPatch,
        title,
        updatedAt: nextUpdatedAt,
      }
    }
    patchTreeTitle(noteTree.value, noteId, title)
  }

  /**
   * Mirrors the server's list order (pinned DESC, updatedAt DESC, id DESC) so a
   * pin toggle can reorder the loaded window in place. Keep in sync with
   * NoteService.listActiveNotes; `updateMeta` deliberately leaves updatedAt
   * untouched, which is what makes this exact rather than approximate.
   */
  function compareNoteSummary(left: NoteSummary, right: NoteSummary) {
    if (left.pinned !== right.pinned) return left.pinned ? -1 : 1
    if (left.updatedAt !== right.updatedAt) return left.updatedAt < right.updatedAt ? 1 : -1
    return right.id - left.id
  }

  async function toggleNotePinned(noteId: number, pinned?: boolean) {
    const summary = notes.value.find((item) => item.id === noteId)
    const currentPinned = activeNote.value?.id === noteId ? Boolean(activeNote.value.pinned) : Boolean(summary?.pinned)
    const nextPinned = pinned ?? !currentPinned
    await patchNoteMeta(noteId, { pinned: nextPinned })
    if (activeNote.value?.id === noteId) {
      activeNote.value.pinned = nextPinned
    }
    if (!summary) {
      // Pinned from a search result: the page is outside the loaded window, so
      // only a reload puts it in place.
      await loadNotes(false, { activate: false })
      return
    }
    summary.pinned = nextPinned
    notes.value = [...notes.value].sort(compareNoteSummary)
  }

  /**
   * Drag-and-drop reorder. The backend owns sibling ordering, so the tree and
   * the flat list are reloaded from it instead of patching two local copies.
   */
  async function moveNote(noteId: number, parentId: number | null, beforeId: number | null = null) {
    await moveNoteApi(noteId, { parentId, beforeId })
    await Promise.all([loadNotes(false, { activate: false }), loadNoteTree()])
    if (activeNote.value?.id === noteId) {
      activeNote.value = { ...activeNote.value, parentId }
    }
  }

  function selectTag(tagId: number | null) {
    activeTagId.value = tagId
    return loadNotes(true)
  }

  function showAllNotes() {
    activeTagId.value = null
    return loadNotes(true)
  }

  function setSurface(surface: WorkspaceSurface) {
    activeSurface.value = surface
  }

  function clearLoadError() {
    loadError.value = null
  }

  function rememberLoadError(error: unknown, fallback: string) {
    const message = getErrorMessage(error) || fallback
    loadError.value = message
  }

  function getErrorMessage(error: unknown) {
    if (!error || typeof error !== 'object') {
      return ''
    }
    const response = (error as { response?: { data?: { message?: string } } }).response
    return response?.data?.message ?? ''
  }

  return {
    tags,
    noteTree,
    notes,
    noteTotal,
    pageNum,
    pageSize,
    notesLoading,
    notesHasMore,
    trashNotes,
    trashTotal,
    trashPageNum,
    trashPageSize,
    trashLoading,
    trashHasMore,
    activeSurface,
    activeTagId,
    activeNoteId,
    activeNote,
    activeShare,
    noteLoading,
    shareLoading,
    treeLoading,
    loadError,
    loadTags,
    loadNoteTree,
    loadNotes,
    loadTrash,
    loadMoreNotes,
    loadMoreTrash,
    init,
    refreshAll,
    openNote,
    selectNote,
    reloadActiveNote,
    closeNote,
    enableActiveShare,
    disableActiveShare,
    createNote,
    createChildNote,
    renameNote,
    moveNote,
    toggleNotePinned,
    updateNoteAppearance,
    moveNoteToTrash,
    restoreFromTrash,
    purgeFromTrash,
    touchNoteSummary,
    selectTag,
    showAllNotes,
    setSurface,
    clearLoadError,
  }
})
