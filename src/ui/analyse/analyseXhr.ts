import { fetchJSON, fetchText } from '../../http'
import { AnalyseData } from '../../lichess/interfaces/analyse'

export function gameAnalysis(gameId: string, color: Color): Promise<AnalyseData> {
  return fetchJSON(`/game/${gameId}/${color}/analysis`)
}

export function requestComputerAnalysis(gameId: string) {
  return fetchText(`/game/${gameId}/request-analysis`, {
    method: 'POST'
  }, true)
}
