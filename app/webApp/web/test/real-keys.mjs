// Lets a spec press a real key. A spec cannot make one itself: a `KeyboardEvent` it dispatches is
// untrusted, so the browser runs the listeners and does nothing a key does — no text in a field, no
// Escape closing a dialog.
//
// ⛔ The page asks on the console, and nothing is ever answered back into it. `page.exposeFunction`
// and `page.evaluate` both run script in the page as a user gesture, and Chromium lets a page refuse
// to close a dialog once per gesture. A bridge that answered through either would refresh that
// allowance on every key, and a spec about a second Escape would pass over the bug it is there for.
// The page learns the key was pressed the way any page does: from its own `keyup`.

/** What a console line starts with when it asks for a key; `RealKeys.kt` writes the same words. */
export const KEY_REQUEST = '##lu-press '

/**
 * Presses every key the page asks for on its console, named as Playwright names it (`Escape`, `7`).
 *
 * A key that cannot be pressed goes to [onError]: the spec only sees a `keyup` that never came, and
 * the reason must not be lost with it.
 */
export const pressRequestedKeys = (page, onError) => {
  page.on('console', async (message) => {
    const text = message.text()
    if (!text.startsWith(KEY_REQUEST)) return
    const key = text.slice(KEY_REQUEST.length)
    try {
      await page.keyboard.press(key)
    } catch (e) {
      onError(`could not press '${key}': ${e.message}`)
    }
  })
}
