import { toast } from '@/utils/toast'

type TableMutationSink = (focusCell?: Element | null) => void

/**
 * DOM-level table structure edits for the IR editor. The composable only knows
 * the table element; the host supplies the sink that re-focuses the cell and
 * records the edit in the note.
 */
export function useTableStructure(syncMutation: TableMutationSink) {
  function getTableRows(table: HTMLTableElement) {
    return Array.from(table.querySelectorAll('tr')) as HTMLTableRowElement[]
  }

  function getMaxColumnCount(table: HTMLTableElement) {
    return Math.max(0, ...getTableRows(table).map((row) => row.cells.length))
  }

  function getCellIndex(cell: HTMLElement) {
    const row = cell.closest('tr') as HTMLTableRowElement | null
    if (!row) return -1
    return Array.from(row.cells).findIndex((item) => item === cell)
  }

  function createEmptyCell(referenceCell?: HTMLTableCellElement) {
    const cell = document.createElement(referenceCell?.tagName.toLowerCase() === 'th' ? 'th' : 'td')
    cell.appendChild(document.createElement('wbr'))
    return cell
  }

  function createEmptyTableRow(columnCount: number) {
    const row = document.createElement('tr')
    for (let i = 0; i < columnCount; i += 1) {
      row.appendChild(createEmptyCell())
    }
    return row
  }

  function insertTableRow(cell: HTMLElement, position: 'above' | 'below') {
    const row = cell.closest('tr') as HTMLTableRowElement | null
    const table = cell.closest('table') as HTMLTableElement | null
    if (!row || !table) return
    if (row.parentElement?.tagName === 'THEAD' && position === 'above') {
      toast.warning('不能在表头上方插入数据行')
      return
    }
    const nextRow = createEmptyTableRow(getMaxColumnCount(table))
    if (row.parentElement?.tagName === 'THEAD') {
      const body = table.tBodies[0] ?? table.createTBody()
      body.insertBefore(nextRow, body.firstElementChild)
    } else {
      row.insertAdjacentElement(position === 'above' ? 'beforebegin' : 'afterend', nextRow)
    }
    syncMutation(nextRow.cells[Math.max(0, getCellIndex(cell))] || nextRow.cells[0])
  }

  function insertTableColumn(cell: HTMLElement, position: 'left' | 'right') {
    const table = cell.closest('table') as HTMLTableElement | null
    const columnIndex = getCellIndex(cell)
    if (!table || columnIndex < 0) return
    const insertIndex = position === 'left' ? columnIndex : columnIndex + 1
    getTableRows(table).forEach((row) => {
      const referenceCell = row.cells[Math.min(columnIndex, row.cells.length - 1)]
      const nextCell = createEmptyCell(referenceCell)
      row.insertBefore(nextCell, row.cells[insertIndex] ?? null)
    })
    syncMutation(table.rows[0]?.cells[insertIndex])
  }

  function deleteTableRow(cell: HTMLElement) {
    const row = cell.closest('tr') as HTMLTableRowElement | null
    const table = cell.closest('table') as HTMLTableElement | null
    if (!row || !table || getTableRows(table).length <= 1) return
    if (row.parentElement?.tagName === 'THEAD') {
      toast.warning('表头行不能删除')
      return
    }
    const fallbackRow = row.nextElementSibling || row.previousElementSibling
    row.remove()
    syncMutation((fallbackRow as HTMLTableRowElement | null)?.cells[0])
  }

  function deleteTableColumn(cell: HTMLElement) {
    const table = cell.closest('table') as HTMLTableElement | null
    const columnIndex = getCellIndex(cell)
    if (!table || columnIndex < 0 || getMaxColumnCount(table) <= 1) return
    getTableRows(table).forEach((row) => row.cells[columnIndex]?.remove())
    syncMutation(table.rows[0]?.cells[Math.max(0, columnIndex - 1)] || table.rows[0]?.cells[0])
  }

  return {
    insertTableRow,
    insertTableColumn,
    deleteTableRow,
    deleteTableColumn,
  }
}
