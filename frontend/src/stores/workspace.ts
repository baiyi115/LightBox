import { defineStore } from 'pinia'
import { ref } from 'vue'
import type {
  FolderTreeNode,
  NoteDetail,
  NoteShareResponse,
  NoteSummary,
  NoteTreeNode,
  PageResponse,
  TagResponse,
} from '@/types/api'
import {
  createNote as createNoteApi,
  deleteNote as deleteNoteApi,
  getNoteDetail,
  listNoteTree,
  listNotes,
  listTrash,
  purgeNote as purgeNoteApi,
  restoreNote as restoreNoteApi,
} from '@/api/note'
import { getFolderTree } from '@/api/folder'
import {
  disableNoteShare as disableNoteShareApi,
  enableNoteShare as enableNoteShareApi,
  getNoteShare,
} from '@/api/share'
import { listTags } from '@/api/tag'

const DEFAULT_NOTE_TITLE = '未命名笔记'
const DEFAULT_NOTE_CONTENT = ''

export type WorkspaceSurface = 'notes' | 'trash'

interface LoadOptions {
  activate?: boolean
}

export const useWorkspaceStore = defineStore('workspace', () => {
  const folders = ref<FolderTreeNode[]>([])
  const tags = ref<TagResponse[]>([])
  const noteTree = ref<NoteTreeNode[]>([])

  const notes = ref<NoteSummary[]>([])
  const noteTotal = ref(0)
  const pageNum = ref(1)
  const pageSize = ref(50)
  const notesLoading = ref(false)

  const trashNotes = ref<NoteSummary[]>([])
  const trashTotal = ref(0)
  const trashPageNum = ref(1)
  const trashPageSize = ref(30)
  const trashLoading = ref(false)

  const activeSurface = ref<WorkspaceSurface>('notes')
  const activeFolderId = ref<number | null>(null)
  const activeTagId = ref<number | null>(null)
  const onlyPinned = ref<boolean | null>(null)

  const activeNoteId = ref<number | null>(null)
  const activeNote = ref<NoteDetail | null>(null)
  const activeShare = ref<NoteShareResponse | null>(null)
  const noteLoading = ref(false)
  const shareLoading = ref(false)
  const treeLoading = ref(false)
  let noteRequestSeq = 0
  let shareRequestSeq = 0
  let notesListSeq = 0

  async function loadFolders() {
    folders.value = await getFolderTree()
  }

  async function loadTags() {
    tags.value = await listTags()
  }

  async function loadNoteTree() {
    treeLoading.value = true
    try {
      noteTree.value = await listNoteTree()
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
      const page: PageResponse<NoteSummary> = await listNotes({
        pageNum: pageNum.value,
        pageSize: pageSize.value,
        folderId: activeFolderId.value ?? undefined,
        tagId: activeTagId.value ?? undefined,
        pinned: onlyPinned.value ?? undefined,
      })
      if (seq === notesListSeq) {
        notes.value = page.records
        noteTotal.value = page.total
      }
    } finally {
      if (seq === notesListSeq) {
        notesLoading.value = false
      }
    }
  }

  async function loadTrash(reset = true, options: LoadOptions = {}) {
    if (reset) {
      trashPageNum.value = 1
    }
    if (options.activate ?? true) {
      activeSurface.value = 'trash'
      closeNote()
    }
    trashLoading.value = true
    try {
      const page = await listTrash({
        pageNum: trashPageNum.value,
        pageSize: trashPageSize.value,
      })
      trashNotes.value = page.records
      trashTotal.value = page.total
    } finally {
      trashLoading.value = false
    }
  }

  async function init() {
    await Promise.all([loadFolders(), loadTags(), loadNoteTree(), loadNotes(true)])
  }

  async function refreshAll() {
    await Promise.all([loadFolders(), loadTags(), loadNoteTree(), loadNotes(false, { activate: false })])
  }

  async function openNote(noteId: number) {
    const requestSeq = ++noteRequestSeq
    const switchingNote = activeNoteId.value !== noteId || activeNote.value?.id !== noteId
    activeSurface.value = 'notes'
    activeNoteId.value = noteId
    activeShare.value = null
    if (switchingNote) {
      activeNote.value = null
    }
    noteLoading.value = true
    try {
      const note = await getNoteDetail(noteId)
      if (requestSeq === noteRequestSeq && activeNoteId.value === noteId) {
        activeNote.value = note
        void loadActiveShare(noteId).catch(() => undefined)
      }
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

  async function loadActiveShare(noteId = activeNoteId.value) {
    if (noteId == null) {
      activeShare.value = null
      return null
    }

    const requestSeq = ++shareRequestSeq
    shareLoading.value = true
    try {
      const share = await getNoteShare(noteId)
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

  async function enableActiveShare() {
    if (activeNoteId.value == null) {
      return null
    }

    const noteId = activeNoteId.value
    const requestSeq = ++shareRequestSeq
    shareLoading.value = true
    try {
      const share = await enableNoteShareApi(noteId)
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

  async function createNote(options: { parentId?: number | null; folderId?: number | null } = {}) {
    const id = await createNoteApi({
      title: DEFAULT_NOTE_TITLE,
      contentMd: DEFAULT_NOTE_CONTENT,
      folderId: options.folderId ?? activeFolderId.value ?? undefined,
      parentId: options.parentId ?? undefined,
    })
    await Promise.all([loadNotes(true), loadNoteTree()])
    await openNote(id)
    return id
  }

  function createChildNote(parentId: number) {
    return createNote({ parentId })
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
    await Promise.all([
      loadTrash(false, { activate: false }),
      loadNotes(false, { activate: false }),
      loadNoteTree(),
    ])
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

  function touchNoteSummary(noteId: number, title: string, updatedAt?: string, detailPatch: Partial<NoteDetail> = {}) {
    const nextUpdatedAt = updatedAt ?? new Date().toISOString()
    const target = notes.value.find((n) => n.id === noteId)
    if (target) {
      target.title = title
      target.updatedAt = nextUpdatedAt
      if (detailPatch.folderId !== undefined) {
        target.folderId = detailPatch.folderId
      }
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

  function selectFolder(folderId: number | null) {
    activeFolderId.value = folderId
    activeTagId.value = null
    return loadNotes(true)
  }

  function selectTag(tagId: number | null) {
    activeTagId.value = tagId
    activeFolderId.value = null
    return loadNotes(true)
  }

  function showAllNotes() {
    activeFolderId.value = null
    activeTagId.value = null
    onlyPinned.value = null
    return loadNotes(true)
  }

  return {
    folders,
    tags,
    noteTree,
    notes,
    noteTotal,
    pageNum,
    pageSize,
    notesLoading,
    trashNotes,
    trashTotal,
    trashPageNum,
    trashPageSize,
    trashLoading,
    activeSurface,
    activeFolderId,
    activeTagId,
    onlyPinned,
    activeNoteId,
    activeNote,
    activeShare,
    noteLoading,
    shareLoading,
    treeLoading,
    loadFolders,
    loadTags,
    loadNoteTree,
    loadNotes,
    loadTrash,
    init,
    refreshAll,
    openNote,
    selectNote,
    reloadActiveNote,
    closeNote,
    loadActiveShare,
    enableActiveShare,
    disableActiveShare,
    createNote,
    createChildNote,
    moveNoteToTrash,
    restoreFromTrash,
    purgeFromTrash,
    touchNoteSummary,
    selectFolder,
    selectTag,
    showAllNotes,
  }
})
