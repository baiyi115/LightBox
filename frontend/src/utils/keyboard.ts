/**
 * True while an IME owns the keyboard. Chrome/Edge mark composition keydowns
 * with `isComposing` and `keyCode` 229; some Windows IMEs only set the legacy
 * field, so both are checked.
 *
 * Callers must return *before* calling `preventDefault()`: Enter and the arrow
 * keys belong to the candidate window until the composition ends, and eating
 * them drops the candidate or breaks page-by-candidate navigation.
 */
export function isComposingKey(event: KeyboardEvent): boolean {
  return event.isComposing || event.keyCode === 229
}
