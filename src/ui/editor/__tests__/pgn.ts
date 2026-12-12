import { INITIAL_FEN } from 'chessops/fen'
import { pgnToFen, makePositionPgn } from '../pgn'

const SCHOLARS_MATE_FEN = 'r1bqkb1r/pppp1Qpp/2n2n2/4p3/2B1P3/8/PPPP1PPP/RNB1K1NR b KQkq - 0 4'

describe('pgnToFen', () => {
  it('replays a bare move list', () => {
    expect(pgnToFen('1. e4 e5 2. Qh5 Nc6 3. Bc4 Nf6 4. Qxf7# 1-0'))
      .toBe(SCHOLARS_MATE_FEN)
  })

  it('reads a full PGN with tag pairs', () => {
    const pgn = [
      '[Event "Casual game"]',
      '[Site "?"]',
      '[Result "1-0"]',
      '',
      '1. e4 e5 2. Qh5 Nc6 3. Bc4 Nf6 4. Qxf7# 1-0',
      '',
    ].join('\n')
    expect(pgnToFen(pgn)).toBe(SCHOLARS_MATE_FEN)
  })

  it('skips comments, variations and annotations', () => {
    const pgn = '1. e4 {good} e5 2. Qh5?! (2. Nf3 Nc6) 2... Nc6 3. Bc4 Nf6?? 4. Qxf7# 1-0'
    expect(pgnToFen(pgn)).toBe(SCHOLARS_MATE_FEN)
  })

  it('skips NAGs and nested variations', () => {
    const pgn = '1. e4 $1 e5 2. Qh5 (2. Nf3 (2. Bc4 Bc5) 2... Nc6) 2... Nc6 3. Bc4 Nf6 4. Qxf7#'
    expect(pgnToFen(pgn)).toBe(SCHOLARS_MATE_FEN)
  })

  it('starts from the FEN tag when there is one', () => {
    const fen = '4k3/8/8/8/8/8/4P3/4K3 w - - 0 1'
    const pgn = `[SetUp "1"]\n[FEN "${fen}"]\n\n1. e4 Kd7 *`
    expect(pgnToFen(pgn)).toBe('8/3k4/8/8/4P3/8/8/4K3 w - - 1 2')
  })

  it('returns the FEN tag position when there are no moves', () => {
    const fen = '4k3/8/8/8/8/8/4P3/4K3 w - - 0 1'
    expect(pgnToFen(`[SetUp "1"]\n[FEN "${fen}"]\n\n*`)).toBe(fen)
  })

  it('accepts castling written with zeroes', () => {
    const pgn = '1. e4 e5 2. Nf3 Nc6 3. Bc4 Bc5 4. 0-0 Nf6'
    expect(pgnToFen(pgn)).toBe('r1bqk2r/pppp1ppp/2n2n2/2b1p3/2B1P3/5N2/PPPP1PPP/RNBQ1RK1 w kq - 6 5')
  })

  it('gives the initial position for an empty move list', () => {
    expect(pgnToFen('*')).toBe(INITIAL_FEN)
  })

  it('rejects an illegal move', () => {
    expect(pgnToFen('1. e4 e5 2. Qh6')).toBeUndefined()
  })

  it('rejects a bad FEN tag', () => {
    expect(pgnToFen('[FEN "not a fen"]\n\n*')).toBeUndefined()
  })

  it('rejects arbitrary text', () => {
    expect(pgnToFen('hello world')).toBeUndefined()
  })
})

describe('makePositionPgn', () => {
  it('omits the FEN tag for the initial position', () => {
    const pgn = makePositionPgn(INITIAL_FEN)
    expect(pgn).not.toContain('[FEN')
    expect(pgn).toContain('[Result "*"]')
  })

  it('writes SetUp and FEN tags for any other position', () => {
    const fen = '4k3/8/8/8/8/8/4P3/4K3 w - - 0 1'
    const pgn = makePositionPgn(fen)
    expect(pgn).toContain('[SetUp "1"]')
    expect(pgn).toContain(`[FEN "${fen}"]`)
  })

  it('round trips through pgnToFen', () => {
    const fen = '4k3/8/8/8/8/8/4P3/4K3 w - - 0 1'
    expect(pgnToFen(makePositionPgn(fen))).toBe(fen)
  })
})
