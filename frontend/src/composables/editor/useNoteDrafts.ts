import { ElMessage } from 'element-plus'
import { confirmAction } from '@/composables/useConfirm'
import type { NoteDetail } from '@/types/api'

const DRAFT_SAVE_DELAY_MS = 2500
const DRAFT_MAX_CONTENT_LENGTH = 500_000
const DRAFT_MAX_COUNT = 8
const DRAFT_INDEX_KEY = 'lightbox_note_draft_index'
const DRAFT_KEY_PREFIX = 'lightbox_note_draft_'

export interface NoteDraft {
  noteId: number
  title: string
  contentMd: string
  updatedAt: string
}

export function useNoteDrafts(options: {
  getNoteId: () => number | null
  getTitle: () => string
  getContent: () => string
  hasPendingChanges: () => boolean
  applyDraft: (draft: NoteDraft) => void
}) {
  let draftTimer: ReturnType<typeof setTimeout> | null = null
  let draftIdleHandle: number | null = null
  // A draft is a version, not a note: one failed save can leave note A with a
  // draft after it was already checked, so tracking note ids alone skipped the
  // prompt and a later successful save silently cleared those edits. Key the
  // "already asked" marker by note + draft timestamp instead.
  const checkedDraftKeys = new Set<string>()

  function draftKey(noteId: number) {
    return `${DRAFT_KEY_PREFIX}${noteId}`
  }

  function readDraftIndex(): Array<{ noteId: number; updatedAt: string }> {
    try {
      const value = JSON.parse(localStorage.getItem(DRAFT_INDEX_KEY) || '[]')
      return Array.isArray(value) ? value.filter((item) => Number.isFinite(item?.noteId)) : []
    } catch {
      return []
    }
  }

  function loadDraft(noteId: number): NoteDraft | null {
    try {
      const value = JSON.parse(localStorage.getItem(draftKey(noteId)) || 'null') as NoteDraft | null
      return value?.noteId === noteId ? value : null
    } catch {
      return null
    }
  }

  function clearDraft(noteId: number) {
    try {
      localStorage.removeItem(draftKey(noteId))
      const index = readDraftIndex().filter((item) => item.noteId !== noteId)
      localStorage.setItem(DRAFT_INDEX_KEY, JSON.stringify(index))
    } catch {
      // Draft cleanup failure must not turn a successful server save into an error.
    }
  }

  function persistCurrentDraft() {
    const noteId = options.getNoteId()
    if (noteId == null || !options.hasPendingChanges()) return
    const contentMd = options.getContent()
    if (contentMd.length > DRAFT_MAX_CONTENT_LENGTH) return
    const draft: NoteDraft = {
      noteId,
      title: options.getTitle(),
      contentMd,
      updatedAt: new Date().toISOString(),
    }
    try {
      localStorage.setItem(draftKey(draft.noteId), JSON.stringify(draft))
      const index = readDraftIndex().filter((item) => item.noteId !== draft.noteId)
      index.unshift({ noteId: draft.noteId, updatedAt: draft.updatedAt })
      for (const expired of index.slice(DRAFT_MAX_COUNT)) {
        localStorage.removeItem(draftKey(expired.noteId))
      }
      localStorage.setItem(DRAFT_INDEX_KEY, JSON.stringify(index.slice(0, DRAFT_MAX_COUNT)))
    } catch {
      // The server save remains primary when browser storage is unavailable or full.
    }
  }

  function scheduleDraftIdleWrite() {
    if (draftIdleHandle != null && 'cancelIdleCallback' in window) {
      window.cancelIdleCallback(draftIdleHandle)
    }
    if ('requestIdleCallback' in window) {
      draftIdleHandle = window.requestIdleCallback(
        () => {
          draftIdleHandle = null
          persistCurrentDraft()
        },
        { timeout: 1000 },
      )
    } else {
      persistCurrentDraft()
    }
  }

  function scheduleDraftSave() {
    if (options.getNoteId() == null) return
    if (draftTimer) clearTimeout(draftTimer)
    draftTimer = setTimeout(() => {
      draftTimer = null
      scheduleDraftIdleWrite()
    }, DRAFT_SAVE_DELAY_MS)
  }

  async function offerDraftRestore(note: NoteDetail) {
    const draft = loadDraft(note.id)
    if (!draft) return
    const promptKey = `${note.id}:${draft.updatedAt}`
    if (checkedDraftKeys.has(promptKey)) return
    checkedDraftKeys.add(promptKey)
    if (draft.title === note.title && draft.contentMd === (note.contentMd || '')) {
      clearDraft(note.id)
      return
    }
    const restore = await confirmAction({
      title: '恢复本地草稿',
      message: '检测到这篇笔记存在尚未同步的本地内容，是否恢复并继续编辑？',
      confirmText: '恢复草稿',
      cancelText: '放弃草稿',
    })
    if (options.getNoteId() !== note.id) {
      // The answer no longer applies to the open note; ask again on return.
      checkedDraftKeys.delete(promptKey)
      return
    }
    if (!restore) {
      clearDraft(note.id)
      return
    }
    options.applyDraft(draft)
    ElMessage.info('已恢复本地草稿')
  }

  function clearDraftTimers() {
    if (draftTimer) {
      clearTimeout(draftTimer)
      draftTimer = null
    }
    if (draftIdleHandle != null && 'cancelIdleCallback' in window) {
      window.cancelIdleCallback(draftIdleHandle)
      draftIdleHandle = null
    }
  }

  function handleBeforeUnload() {
    persistCurrentDraft()
  }

  return {
    scheduleDraftSave,
    persistCurrentDraft,
    clearDraft,
    offerDraftRestore,
    clearDraftTimers,
    handleBeforeUnload,
  }
}
