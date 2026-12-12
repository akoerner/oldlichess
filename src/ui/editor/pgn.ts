import { Rules } from 'chessops/types'
import { Position } from 'chessops/chess'
import { makeFen, parseFen, INITIAL_FEN } from 'chessops/fen'
import { parseSan } from 'chessops/san'
import { defaultPosition, setupPosition } from 'chessops/variant'

const RESULTS = ['1-0', '0-1', '1/2-1/2', '*']

const TAG_PAIR_SOURCE = '\\[\\s*(\\w+)\\s+"((?:[^"\\\\]|\\\\.)*)"\\s*\\]'

function tagPairs(pgn: string): Map<string, string> {
  const tags = new Map<string, string>()
  const re = new RegExp(TAG_PAIR_SOURCE, 'g')
  let match: RegExpExecArray | null
  while ((match = re.exec(pgn)) !== null) {
    tags.set(match[1].toLowerCase(), match[2].replace(/\\(.)/g, '$1'))
  }
  return tags
}

// Everything that is not a tag pair, a comment, a variation or an escaped
// line, i.e. the moves of the main line and the tokens between them.
function movetextOf(pgn: string): string {
  const text = pgn.replace(new RegExp(TAG_PAIR_SOURCE, 'g'), ' ')
  let out = ''
  let variation = 0
  for (let i = 0; i < text.length; i++) {
    const c = text[i]
    if (c === '{') {
      const end = text.indexOf('}', i)
      i = end < 0 ? text.length : end
    } else if (c === ';') {
      const end = text.indexOf('\n', i)
      i = end < 0 ? text.length : end
    } else if (c === '(') {
      variation++
    } else if (c === ')') {
      if (variation > 0) variation--
    } else if (variation === 0) {
      out += c
    }
  }
  return out
}

function sanTokens(movetext: string): string[] {
  const tokens: string[] = []
  for (const raw of movetext.split(/\s+/)) {
    if (raw.length === 0 || RESULTS.includes(raw) || raw.startsWith('$')) continue
    let token = raw.replace(/^\d+\.+/, '').replace(/[?!]+$/, '')
    if (token.length === 0 || /^\d+$/.test(token) || /^\.+$/.test(token)) continue
    // some writers use zeroes for castling
    if (/^0-0(-0)?[+#]?$/.test(token)) token = token.replace(/0/g, 'O')
    tokens.push(token)
  }
  return tokens
}

function startingPosition(fen: string | undefined, rules: Rules): Position | undefined {
  if (fen === undefined) return defaultPosition(rules)
  return parseFen(fen.trim()).unwrap(
    setup => setupPosition(rules, setup).unwrap<Position | undefined>(pos => pos, () => undefined),
    () => undefined,
  )
}

// Replays the main line of a PGN and returns the FEN of the final position,
// or undefined if the PGN cannot be read.
export function pgnToFen(pgn: string, rules: Rules = 'chess'): string | undefined {
  const pos = startingPosition(tagPairs(pgn).get('fen'), rules)
  if (pos === undefined) return undefined

  for (const san of sanTokens(movetextOf(pgn))) {
    const move = parseSan(pos, san)
    if (move === undefined) return undefined
    pos.play(move)
  }

  return makeFen(pos.toSetup(), { promoted: rules === 'crazyhouse' })
}

// A PGN holding a single position, for a board that has no move history.
export function makePositionPgn(fen: string): string {
  const tags: ReadonlyArray<readonly [string, string]> = [
    ['Event', '?'],
    ['Site', '?'],
    ['Date', '????.??.??'],
    ['Round', '?'],
    ['White', '?'],
    ['Black', '?'],
    ['Result', '*'],
    ...(fen === INITIAL_FEN ? [] : [['SetUp', '1'] as const, ['FEN', fen] as const]),
  ]
  return tags.map(([name, value]) => `[${name} "${value}"]`).join('\n') + '\n\n*\n'
}
