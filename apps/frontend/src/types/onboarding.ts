/** 首次引导状态：按当前组织只读汇总连接器与拓扑就绪情况。 */

export interface ConnectorStep {
  ready: boolean
  total: number
  connected: number
  hint: string
}

export interface TopologyStep {
  ready: boolean
  versionNo: number
  nodeCount: number
  edgeCount: number
  source: string | null
  hint: string
}

export interface OnboardingView {
  completed: boolean
  connectors: ConnectorStep
  topology: TopologyStep
}
