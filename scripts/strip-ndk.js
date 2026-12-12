#!/usr/bin/env node

/**
 * Removes the ndk-build hooks from the two Stockfish capacitor plugins, so the
 * Android project builds without the Android NDK.
 *
 * The NDK ships as linux-x86_64 binaries only, so it cannot run on an arm64
 * phone. Without it the plugins still compile as plain Java: the engine's
 * shared library is simply absent, System.loadLibrary fails, and the plugin
 * reports an unsupported architecture. Everything but local engine analysis
 * keeps working.
 *
 * Runs against node_modules, so it must run after every npm install/ci.
 * Idempotent.
 */

const path = require('path')
const fs = require('fs')

const rootDir = path.join(__dirname, '..')

const targets = [
  'capacitor-stockfish',
  'capacitor-stockfish-variants',
].map(pkg => path.join(rootDir, 'node_modules', pkg, 'android', 'build.gradle'))

// Drops `externalNativeBuild { ... }`, matching braces so nested blocks go too.
function dropBlocks(content, keyword) {
  let out = ''
  let i = 0
  while (i < content.length) {
    const start = content.indexOf(keyword, i)
    if (start === -1) {
      out += content.slice(i)
      break
    }
    const brace = content.indexOf('{', start)
    if (brace === -1) {
      out += content.slice(i)
      break
    }
    let depth = 0
    let end = brace
    while (end < content.length) {
      if (content[end] === '{') depth++
      else if (content[end] === '}') {
        depth--
        if (depth === 0) break
      }
      end++
    }
    if (depth !== 0) {
      out += content.slice(i)
      break
    }
    // keep the indentation of the line the block started on
    const lineStart = content.lastIndexOf('\n', start) + 1
    out += content.slice(i, lineStart)
    i = end + 1
    // swallow the rest of the closing line
    if (content[i] === '\n') i++
  }
  return out
}

let patched = 0

for (const file of targets) {
  if (!fs.existsSync(file)) {
    console.error(`${path.relative(rootDir, file)} not found, run npm ci first.`)
    process.exit(1)
  }

  const before = fs.readFileSync(file, 'utf-8')
  let after = dropBlocks(before, 'externalNativeBuild')
  after = after.replace(/^[ \t]*ndkVersion\s+.*$\r?\n/mg, '')

  if (after === before) {
    console.log(`${path.relative(rootDir, file)}: already stripped.`)
  } else {
    fs.writeFileSync(file, after, 'utf-8')
    console.log(`${path.relative(rootDir, file)}: ndk-build removed.`)
    patched++
  }
}

if (patched > 0) {
  console.log('Local engine analysis will not work in this build.')
}
