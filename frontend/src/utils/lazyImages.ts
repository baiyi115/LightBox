/**
 * Vditor injects note images with no loading hint, so a long note fetches every
 * attachment before the reader scrolls to it. Mark them lazy once the DOM is in
 * place; images already carrying an explicit policy are left alone.
 */
export function markImagesLazy(root: HTMLElement | null | undefined) {
  if (!root) return
  for (const image of root.querySelectorAll<HTMLImageElement>('img')) {
    if (!image.hasAttribute('loading')) image.loading = 'lazy'
    if (!image.hasAttribute('decoding')) image.decoding = 'async'
  }
}
