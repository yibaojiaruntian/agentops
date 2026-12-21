<script setup lang="ts">
import { computed } from 'vue'
import type { TopologyNode, TopologyView } from '@/types/forensics'
import { TOPOLOGY_STATUS_LABELS } from '@/types/forensics'
import { edgeSourceLabel, nodeKindLabel, versionSourceLabel } from '@/types/topology'
import { useForensicsStoreSafe } from '@/stores/forensics'

/** 拓扑视图；未传 props 时回退到全局取证 store。 */
const props = defineProps<{ topology?: TopologyView | null }>()

const store = useForensicsStoreSafe()

const topology = computed<TopologyView | null>(() =>
  props.topology !== undefined ? props.topology : (store?.topology ?? null)
)

const NODE_W = 140
const NODE_H = 54
const GAP_X = 24
const GAP_Y = 30
const MARGIN = 20

/**
 * 节点配色跟随主题令牌：根因/受影响/健康分别取状态色的描边与文字，
 * 填充用状态色的 soft 底，保证浅色主题下不糊。
 */
const COLORS: Record<string, { stroke: string; fill: string; text: string }> = {
  root: { stroke: 'var(--err)', fill: 'var(--err-soft)', text: 'var(--err-ink)' },
  affected: { stroke: 'var(--warn)', fill: 'var(--warn-soft)', text: 'var(--warn-ink)' },
  suspect: { stroke: 'var(--warn)', fill: 'var(--warn-soft)', text: 'var(--warn-ink)' },
  healthy: { stroke: 'var(--ok)', fill: 'var(--ok-soft)', text: 'var(--ok-ink)' },
  unknown: { stroke: 'var(--line-3)', fill: 'var(--tint-2)', text: 'var(--text-3)' }
}

function color(status: string) {
  return COLORS[status] ?? COLORS.unknown
}

function statusLabel(status: string) {
  return TOPOLOGY_STATUS_LABELS[status as keyof typeof TOPOLOGY_STATUS_LABELS] ?? '未知'
}

function fmtDuration(ms: number) {
  if (!Number.isFinite(ms)) return '—'
  return ms >= 1000 ? (ms / 1000).toFixed(1) + 's' : ms.toFixed(1) + 'ms'
}

/** 计算直线与矩形边界的交点，避免边穿过节点。 */
function borderPoint(node: { x: number; y: number }, tx: number, ty: number) {
  const cx = node.x + NODE_W / 2
  const cy = node.y + NODE_H / 2
  const dx = tx - cx
  const dy = ty - cy
  if (dx === 0 && dy === 0) return { x: cx, y: cy }
  const scale = 1 / Math.max(Math.abs(dx) / (NODE_W / 2), Math.abs(dy) / (NODE_H / 2))
  return { x: cx + dx * scale, y: cy + dy * scale }
}

interface LayoutNode extends TopologyNode {
  x: number
  y: number
}

interface LayoutEdge {
  key: string
  d: string
  hot: boolean
  from: string
  to: string
  source: string | null
}

interface Layout {
  nodes: LayoutNode[]
  edges: LayoutEdge[]
  width: number
  height: number
}

/**
 * 稳定自动布局：按依赖深度分层（入口为第 0 层，越深越靠下），
 * 同层内按服务名排序后横向均分，同一份数据永远得到同一张图。
 */
const layout = computed<Layout>(() => {
  const topo = topology.value
  const empty: Layout = { nodes: [], edges: [], width: 720, height: 250 }
  if (!topo || !topo.available || !topo.nodes.length) return empty

  const names = topo.nodes.map((n) => n.service)
  const incoming = new Map<string, string[]>()
  for (const name of names) incoming.set(name, [])
  for (const edge of topo.edges) {
    if (!incoming.has(edge.to)) continue
    if (!names.includes(edge.from)) continue
    incoming.get(edge.to)!.push(edge.from)
  }

  const depthCache = new Map<string, number>()
  const visiting = new Set<string>()
  const depthOf = (name: string): number => {
    const cached = depthCache.get(name)
    if (cached !== undefined) return cached
    if (visiting.has(name)) return 0
    visiting.add(name)
    const preds = incoming.get(name) ?? []
    const depth = preds.length === 0 ? 0 : Math.max(...preds.map(depthOf)) + 1
    visiting.delete(name)
    depthCache.set(name, depth)
    return depth
  }
  for (const name of names) depthOf(name)

  const layers = new Map<number, TopologyNode[]>()
  for (const node of topo.nodes) {
    const depth = depthCache.get(node.service) ?? 0
    const bucket = layers.get(depth)
    if (bucket) bucket.push(node)
    else layers.set(depth, [node])
  }
  const depths = Array.from(layers.keys()).sort((a, b) => a - b)
  const maxCount = depths.reduce((max, d) => Math.max(max, layers.get(d)!.length), 0)
  const contentWidth = maxCount * NODE_W + Math.max(0, maxCount - 1) * GAP_X

  const positioned = new Map<string, LayoutNode>()
  for (const depth of depths) {
    const row = layers.get(depth)!.slice().sort((a, b) => a.service.localeCompare(b.service))
    const rowWidth = row.length * NODE_W + Math.max(0, row.length - 1) * GAP_X
    const startX = MARGIN + (contentWidth - rowWidth) / 2
    row.forEach((node, i) => {
      positioned.set(node.service, {
        ...node,
        x: startX + i * (NODE_W + GAP_X),
        y: MARGIN + depth * (NODE_H + GAP_Y)
      })
    })
  }

  const edges: LayoutEdge[] = []
  for (const edge of topo.edges) {
    const a = positioned.get(edge.from)
    const b = positioned.get(edge.to)
    if (!a || !b) continue
    const p1 = borderPoint(a, b.x + NODE_W / 2, b.y + NODE_H / 2)
    const p2 = borderPoint(b, a.x + NODE_W / 2, a.y + NODE_H / 2)
    const hot = !!topo.root && (edge.from === topo.root || edge.to === topo.root)
    const sameRow = a.y === b.y
    const backward = b.y < a.y
    let d: string
    if (sameRow || backward) {
      const mx = (p1.x + p2.x) / 2
      const my = (p1.y + p2.y) / 2 - (sameRow ? 48 : 0)
      d = 'M ' + p1.x + ' ' + p1.y + ' Q ' + mx + ' ' + my + ' ' + p2.x + ' ' + p2.y
    } else {
      d = 'M ' + p1.x + ' ' + p1.y + ' L ' + p2.x + ' ' + p2.y
    }
    edges.push({ key: edge.from + '>' + edge.to, d, hot, from: edge.from, to: edge.to, source: edge.source ?? null })
  }

  const width = Math.max(720, MARGIN * 2 + contentWidth)
  const height = Math.max(250, MARGIN * 2 + depths.length * NODE_H + (depths.length - 1) * GAP_Y)
  return { nodes: Array.from(positioned.values()), edges, width, height }
})

const edgeMeta = computed(() => {
  const topo = topology.value
  const map = new Map<string, { callCount: number; avgDurationMs: number }>()
  for (const edge of topo?.edges ?? []) {
    map.set(edge.from + '>' + edge.to, {
      callCount: edge.callCount,
      avgDurationMs: edge.avgDurationMs
    })
  }
  return map
})

function nodeHasStats(node: TopologyNode) {
  return node.spanCount > 0 || node.selfDurationMs > 0
}

/** 受管拓扑没有调用链统计时，节点副标题展示节点类型。 */
function nodeSubtitle(node: LayoutNode) {
  if (nodeHasStats(node)) {
    return node.spanCount + ' spans · ' + fmtDuration(node.selfDurationMs)
  }
  return nodeKindLabel(node.kind)
}

function edgeTitle(edge: LayoutEdge) {
  const meta = edgeMeta.value.get(edge.key)
  const sourceText = edgeSourceLabel(edge.source)
  if (!meta || (meta.callCount === 0 && meta.avgDurationMs === 0)) {
    return edge.from + ' → ' + edge.to + '：来源 ' + sourceText
  }
  return (
    edge.from +
    ' → ' +
    edge.to +
    '：调用 ' +
    meta.callCount +
    ' 次，平均 ' +
    fmtDuration(meta.avgDurationMs) +
    '，来源 ' +
    sourceText
  )
}

function nodeTitle(node: LayoutNode) {
  const name = node.displayName ? node.service + '（' + node.displayName + '）' : node.service
  const detail = nodeHasStats(node)
    ? '，' + node.spanCount + ' spans，自耗时 ' + fmtDuration(node.selfDurationMs)
    : '，' + nodeKindLabel(node.kind)
  return name + '：' + statusLabel(node.status) + detail
}

const unavailableReason = computed(() => {
  const topo = topology.value
  if (!topo) return '尚未加载服务拓扑数据。'
  if (topo.available) return ''
  return topo.error || '尚未配置服务拓扑，请在服务拓扑页维护或同步服务器部署'
})
</script>

<template>
  <section class="panel topology-panel">
    <div class="panel-head">
      <h2 class="panel-title">
        <svg class="ico" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><rect x="3" y="3" width="7" height="7" rx="1"/><rect x="14" y="3" width="7" height="7" rx="1"/><rect x="8" y="14" width="8" height="7" rx="1"/><path d="M6.5 10v2h11v-2M12 12v2"/></svg>
        服务拓扑 <span class="sub">· 级联关系</span>
        <span v-if="topology?.available && topology.versionNo" class="topo-version mono">
          v{{ topology.versionNo }} · {{ versionSourceLabel(topology.versionSource) }}
        </span>
      </h2>
      <div class="topo-legend" aria-label="图例">
        <span><i class="lg-err"></i>根因</span>
        <span><i class="lg-warn"></i>受影响</span>
        <span><i class="lg-warn"></i>告警线索</span>
        <span><i class="lg-ok"></i>健康</span>
        <span><i class="lg-line"></i>未知</span>
      </div>
    </div>

    <div class="panel-body">
      <template v-if="topology && !topology.available">
        <el-alert
          type="info"
          show-icon
          :closable="false"
          title="服务拓扑不可用"
          :description="unavailableReason"
        />
        <div class="topo-unavailable-link">
          <a class="topo-link" href="/topology">前往服务拓扑页维护节点与依赖边，或同步服务器部署</a>
        </div>
      </template>
      <div v-else-if="!topology" class="empty">尚未加载服务拓扑数据。</div>
      <div v-else-if="!layout.nodes.length" class="empty">该事故没有可展示的服务拓扑。</div>
      <template v-else>
        <div class="topo-wrap">
          <svg
            class="topo-svg"
            :viewBox="'0 0 ' + layout.width + ' ' + layout.height"
            role="img"
            aria-label="微服务调用拓扑"
          >
            <defs>
              <marker id="fn-arrow" viewBox="0 0 10 10" refX="8" refY="5" markerWidth="7" markerHeight="7" orient="auto-start-reverse">
                <path d="M0 0 L10 5 L0 10 z" class="arrow-line" />
              </marker>
              <marker id="fn-arrow-hot" viewBox="0 0 10 10" refX="8" refY="5" markerWidth="7" markerHeight="7" orient="auto-start-reverse">
                <path d="M0 0 L10 5 L0 10 z" class="arrow-hot" />
              </marker>
            </defs>
            <g v-for="e in layout.edges" :key="e.key">
              <path
                :d="e.d"
                fill="none"
                :class="e.hot ? 'edge-hot' : 'edge-line'"
                :stroke-width="e.hot ? 1.8 : 1.3"
                :marker-end="e.hot ? 'url(#fn-arrow-hot)' : 'url(#fn-arrow)'"
              >
                <title>{{ edgeTitle(e) }}</title>
              </path>
            </g>
            <g
              v-for="n in layout.nodes"
              :key="n.service"
              class="topo-node"
              :data-service="n.service"
              :transform="'translate(' + n.x + ',' + n.y + ')'"
            >
              <title>{{ nodeTitle(n) }}</title>
              <rect
                :width="NODE_W"
                :height="NODE_H"
                rx="10"
                :fill="color(n.status).fill"
                :stroke="color(n.status).stroke"
                :stroke-width="n.status === 'root' ? 2 : 1.2"
                :stroke-dasharray="n.status === 'suspect' ? '5 3' : undefined"
              />
              <text x="12" y="18" :fill="color(n.status).text" font-size="11.5" font-weight="600" class="mono">{{ n.service }}</text>
              <text x="12" y="33" font-size="9.5" class="mono node-sub">{{ nodeSubtitle(n) }}</text>
              <text x="12" y="47" :fill="color(n.status).stroke" font-size="10" font-weight="600">{{ statusLabel(n.status) }}</text>
            </g>
          </svg>
        </div>
        <div class="topo-note">
          <template v-if="topology?.versionNo">
            拓扑版本：<b class="mono">v{{ topology.versionNo }}</b>（{{ versionSourceLabel(topology.versionSource) }}，生效于
            <span class="mono">{{ topology.effectiveFrom || '—' }}</span>）。
          </template>
          <template v-if="topology?.root">
            根因：<b class="mono">{{ topology.root }}</b>；受影响 = 根因在受管拓扑上的直接下游。
          </template>
          <template v-else>尚未确认根因：节点仅按告警线索着色，不提前标红。</template>
          <template v-if="topology?.sampleDir">
            样本目录：<span class="mono">{{ topology.sampleDir }}</span>
          </template>
        </div>
      </template>
    </div>
  </section>
</template>

<style scoped>
.topo-version {
  margin-left: 6px;
  padding: 1px 7px;
  border: 1px solid var(--accent-line);
  border-radius: 999px;
  background: var(--accent-soft);
  color: var(--accent-ink);
  font-size: 10.5px;
  font-weight: 600;
  line-height: 1.6;
  white-space: nowrap;
}
.topo-unavailable-link {
  margin-top: 8px;
  font-size: 11.5px;
}
.topo-link {
  color: var(--accent-ink);
  text-decoration: none;
}
.topo-link:hover {
  text-decoration: underline;
}
.lg-err { background: var(--err); }
.lg-warn { background: var(--warn); }
.lg-ok { background: var(--ok); }
.lg-line { background: var(--line-3); }
.edge-line { stroke: var(--line-2); }
.edge-hot { stroke: var(--err); }
.arrow-line { fill: var(--line-3); }
.arrow-hot { fill: var(--err); }
.node-sub { fill: var(--text-3); }
</style>
