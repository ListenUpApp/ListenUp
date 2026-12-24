import { test } from 'node:test'
import assert from 'node:assert/strict'
import { EventEmitter } from 'node:events'
import { KEY_REQUEST, pressRequestedKeys } from './real-keys.mjs'

/** A page that remembers the keys pressed on it, and refuses the one named `Nope`. */
const fakePage = () => {
  const pressed = []
  const page = Object.assign(new EventEmitter(), {
    keyboard: {
      press: async (key) => {
        if (key === 'Nope') throw new Error('Unknown key: "Nope"')
        pressed.push(key)
      },
    },
  })
  return { page, pressed, log: (text) => page.emit('console', { text: () => text }) }
}

const settled = () => new Promise((resolve) => setImmediate(resolve))

test('a requested key is pressed', async () => {
  const { page, pressed, log } = fakePage()
  pressRequestedKeys(page, assert.fail)

  log(`${KEY_REQUEST}Escape`)
  await settled()

  assert.deepEqual(pressed, ['Escape'])
})

test('every other console line is left alone', async () => {
  const { page, pressed, log } = fakePage()
  pressRequestedKeys(page, assert.fail)

  log("##teamcity[testStarted name='x']")
  log(`a spec that mentions ${KEY_REQUEST}Escape`)
  await settled()

  assert.deepEqual(pressed, [])
})

test('a key that cannot be pressed is reported by name, not swallowed', async () => {
  const { page, pressed, log } = fakePage()
  const errors = []
  pressRequestedKeys(page, (e) => errors.push(e))

  log(`${KEY_REQUEST}Nope`)
  await settled()

  assert.deepEqual(errors, [`could not press 'Nope': Unknown key: "Nope"`])
  assert.deepEqual(pressed, [])
})
