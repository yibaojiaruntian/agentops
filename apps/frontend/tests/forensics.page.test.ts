import { afterEach, describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import { createPinia } from 'pinia'
import ElementPlus from 'element-plus'
import TopologyPanel from '@/components/TopologyPanel.vue'
import FunnelPanel from '@/components/FunnelPanel.vue'
import EvidenceLedger from '@/components/EvidenceLedger.vue'
import ReportCard from '@/components/ReportCard.vue'
import type { DiagnosisReport, EvidenceItem, FunnelView, TopologyView } from '@/types/forensics'

function report(): DiagnosisReport {
  return {
    id: 1,
    incidentId: 1,
    method: 'agent',
    verdict: 'likely',
    confidence: 'moderate',
    rootCauseService: 'product-service',
    faultType: 'cpu',
    explanation: 'product-service 的 span 均耗时 163.3ms，占该 span 总耗时 100%。',
    nextSteps: '扩容 product-service 并复核限流配置。',
    model: 'deepseek-chat',
    cost: 0.032433,
    durationMs: 12345,
    evidence: [
      {
        id: 'E01',
        evidenceType: 'trace',
        source: 'traces.json',
        locator: 'product-service | POST /product/stock/deduct | 自耗时(均)=163.3ms',
        observation: 'product-service 的 span 均耗时 163.3ms。',
        supports: 'support'
      }
    ],
    ruledOut: [{ item: '慢 SQL（slow_sql）', basis: 'metrics.csv 中 p50/p95/p99 全程无抬升。' }],
    notObtained: ['容器 CPU 配额上限未采集。'],
    createdAt: '2026-12-16T13:24:33'
  }
}

function evidence(): EvidenceItem[] {
  return [
    {
      id: 'E01',
      evidenceType: 'trace',
      source: 'traces.json',
      locator: 'product-service | POST /product/stock/deduct | 自耗时(均)=163.3ms',
      observation: 'product-service 的 span 均耗时 163.3ms。',
      supports: 'support'
    },
    {
      id: 'X1',
      evidenceType: 'metric',
      source: 'metrics.csv',
      locator: '慢 SQL（slow_sql）',
      observation: 'metrics.csv 中 p50/p95/p99 全程无抬升。',
      supports: 'rule_out'
    },
    {
      id: 'N1',
      evidenceType: 'runtime',
      source: 'docker stats',
      locator: '容器 CPU 配额上限',
      observation: '容器 CPU 配额上限、cgroup CPU throttling 计数未采集。',
      supports: 'not_obtained'
    }
  ]
}

function topology(): TopologyView {
  return {
    available: true,
    sampleDir: 'incident_20261216_132117',
    root: 'product-service',
    nodes: [
      { service: 'gateway-service', status: 'healthy', spanCount: 576, selfDurationMs: 2548.2 },
      { service: 'product-service', status: 'root', spanCount: 1203, selfDurationMs: 108531 }
    ],
    edges: [
      { from: 'gateway-service', to: 'product-service', callCount: 576, totalDurationMs: 368000, avgDurationMs: 638.9 }
    ],
    error: null
  }
}

function managedTopology(): TopologyView {
  return {
    available: true,
    sampleDir: null,
    root: 'product-service',
    nodes: [
      {
        service: 'gateway-service',
        status: 'healthy',
        spanCount: 0,
        selfDurationMs: 0,
        displayName: '网关',
        kind: 'business',
        active: true
      },
      {
        service: 'product-service',
        status: 'root',
        spanCount: 0,
        selfDurationMs: 0,
        displayName: '商品服务',
        kind: 'business',
        active: true
      },
      {
        service: 'custom-db',
        status: 'affected',
        spanCount: 0,
        selfDurationMs: 0,
        kind: 'external',
        active: true
      }
    ],
    edges: [
      {
        from: 'product-service',
        to: 'custom-db',
        callCount: 0,
        totalDurationMs: 0,
        avgDurationMs: 0,
        source: 'manual'
      }
    ],
    error: null,
    versionNo: 3,
    versionSource: 'manual',
    effectiveFrom: '2026-12-19 21:00:00'
  }
}

function funnel(): FunnelView {
  return {
    stages: { raw: 4, stripped: 1, candidate: 1, candidateServices: 1, pending: 2 },
    items: [
      {
        id: 97,
        service: 'gateway-service',
        metric: 'p95_ms',
        value: 381.68,
        threshold: 200,
        status: 'resolved',
        receivedAt: '2026-12-16T13:21:17.188153',
        decision: 'candidate',
        reason: '根因服务本身'
      }
    ],
    conserved: true
  }
}

/** 各面板的挂载配置保持一致：Pinia + Element Plus。 */
const globalMount = {
  global: { plugins: [createPinia(), ElementPlus] },
  attachTo: document.body
}

afterEach(() => {
  document.body.innerHTML = ''
})

describe('TopologyPanel 服务拓扑', () => {
  it('渲染标题、图例与全部拓扑节点', () => {
    const wrapper = mount(TopologyPanel, {
      ...globalMount,
      props: {
      topology: topology()
      }
    })
    const text = wrapper.text()

    expect(text).toContain('服务拓扑')
    expect(text).toContain('级联关系')
    expect(text).toContain('根因')
    expect(text).toContain('受影响')
    expect(text).toContain('健康')
    expect(text).toContain('未知')

    const nodes = wrapper.findAll('.topo-node')
    expect(nodes).toHaveLength(2)
    expect(nodes.map((n) => n.attributes('data-service'))).toEqual([
      'gateway-service',
      'product-service'
    ])
    expect(text).toContain('1203 spans')
    expect(text).toContain('product-service')
    wrapper.unmount()
  })

  it('画出一条调用边并标注根因', () => {
    const wrapper = mount(TopologyPanel, {
      ...globalMount,
      props: {
      topology: topology()
      }
    })
    expect(wrapper.findAll('path').length).toBeGreaterThan(0)
    expect(wrapper.text()).toContain('incident_20261216_132117')
    wrapper.unmount()
  })

  it('拓扑不可用时展示不可用原因', () => {
    const wrapper = mount(TopologyPanel, {
      ...globalMount,
      props: {
        topology: {
          available: false,
          sampleDir: null,
          root: null,
          nodes: [],
          edges: [],
          error: '未找到该事故对应的调用链样本目录'
        }
      }
    })
    const text = wrapper.text()
    expect(text).toContain('服务拓扑不可用')
    expect(text).toContain('未找到该事故对应的调用链样本目录')
    expect(text).toContain('前往服务拓扑页')
    expect(wrapper.findAll('.topo-node')).toHaveLength(0)
    wrapper.unmount()
  })

  it('受管拓扑展示版本信息、节点类型与边来源', () => {
    const wrapper = mount(TopologyPanel, {
      ...globalMount,
      props: {
        topology: managedTopology()
      }
    })
    const text = wrapper.text()
    expect(text).toContain('v3 · 人工维护')
    expect(text).toContain('拓扑版本：v3（人工维护，生效于 2026-12-19 21:00:00）')
    expect(text).toContain('受影响 = 根因在受管拓扑上的直接下游')
    expect(text).toContain('业务服务')
    expect(text).toContain('外部依赖')
    expect(wrapper.findAll('.topo-node')).toHaveLength(3)
    expect(wrapper.findAll('path title').map((t) => t.text())).toContain('product-service → custom-db：来源 人工')
    expect(wrapper.findAll('g.topo-node title').map((t) => t.text())).toContain(
      'product-service（商品服务）：根因，业务服务'
    )
    wrapper.unmount()
  })
})

describe('FunnelPanel 告警漏斗', () => {
  it('渲染四级漏斗与数量守恒说明', () => {
    const wrapper = mount(FunnelPanel, {
      ...globalMount,
      props: {
      funnel: funnel(), hasReport: true
      }
    })
    const text = wrapper.text()

    expect(text).toContain('告警漏斗')
    expect(text).toContain('原始告警（同簇 ±5 分钟）')
    expect(text).toContain('剥离下游受害')
    expect(text).toContain('根因候选')
    expect(text).toContain('待核查')
    expect(text).toContain('数量守恒（按告警条数）：4 = 剥离 1 + 候选 1 + 待核查 2')
    expect(text).toContain('根因候选归并为 1 个服务')
    wrapper.unmount()
  })

  it('展开剥离详情后逐条列出告警', async () => {
    const wrapper = mount(FunnelPanel, {
      ...globalMount,
      props: {
      funnel: funnel(), hasReport: true
      }
    })
    expect(wrapper.text()).not.toContain('#97')

    const btn = wrapper.findAll('button').find((b) => b.text().includes('展开剥离详情'))
    expect(btn).toBeTruthy()
    await btn!.trigger('click')

    const text = wrapper.text()
    expect(text).toContain('#97')
    expect(text).toContain('gateway-service')
    expect(text).toContain('p95_ms')
    expect(text).toContain('381.68')
    expect(text).toContain('根因候选')
    wrapper.unmount()
  })

  it('未执行诊断时提示只统计原始告警', () => {
    const wrapper = mount(FunnelPanel, {
      ...globalMount,
      props: {
      funnel: funnel(), hasReport: false
      }
    })
    expect(wrapper.text()).toContain('尚未执行诊断：只统计原始告警，不做剥离与候选判定。')
    wrapper.unmount()
  })
})

describe('EvidenceLedger 证据账本', () => {
  it('分组渲染支持性证据、排除项与未获取项', () => {
    const wrapper = mount(EvidenceLedger, {
      ...globalMount,
      props: {
      evidence: evidence(), report: null
      }
    })
    const text = wrapper.text()

    expect(text).toContain('证据账本')
    expect(text).toContain('E01')
    expect(text).toContain('X1')
    expect(text).toContain('N1')
    expect(text).toContain('traces.json')
    expect(text).toContain('metrics.csv')
    expect(text).toContain('慢 SQL（slow_sql）')
    expect(text).toContain('cgroup CPU throttling 计数未采集。')
    wrapper.unmount()
  })

  it('没有证据时给出空态说明', () => {
    const wrapper = mount(EvidenceLedger, {
      ...globalMount,
      props: {
      evidence: [], report: null
      }
    })
    expect(wrapper.text()).toContain('尚未执行诊断，暂无证据。没有数据支撑的推断不会显示证据徽章。')
    wrapper.unmount()
  })

  it('证据缺失时回退到诊断报告里的证据与排除项', () => {
    const wrapper = mount(EvidenceLedger, {
      ...globalMount,
      props: {
      evidence: [], report: report()
      }
    })
    const text = wrapper.text()
    expect(text).toContain('E01')
    expect(text).toContain('X1')
    expect(text).toContain('N1')
    wrapper.unmount()
  })
})

describe('ReportCard 诊断结论卡', () => {
  it('渲染状态芯片、结论映射与根因高亮', () => {
    const wrapper = mount(ReportCard, {
      ...globalMount,
      props: {
      report: report()
      }
    })
    const text = wrapper.text()

    expect(text).toContain('Analysis Complete')
    expect(text).toContain('可能成立')
    expect(text).toContain('likely')
    expect(text).toContain('中等')
    expect(text).toContain('Incident Summary')
    expect(text).toContain('Root Cause')
    expect(text).toContain('Suggested Next Steps')
    expect(text).toContain('扩容 product-service 并复核限流配置。')
    expect(text).toContain('CPU 占用')
    expect(wrapper.find('strong.hl-svc').exists()).toBe(true)
    wrapper.unmount()
  })

  it('显式标注报告来源日期、模型与费用', () => {
    const wrapper = mount(ReportCard, {
      ...globalMount,
      props: {
      report: report()
      }
    })
    expect(wrapper.text()).toContain('来自 2026-12-16 的真实诊断（deepseek-chat，费用 0.0324 元）')
    wrapper.unmount()
  })

  it('没有报告时给出占位空态', () => {
    const wrapper = mount(ReportCard, {
      ...globalMount,
      props: {
      report: null
      }
    })
    const text = wrapper.text()
    expect(text).toContain('尚未执行诊断')
    expect(text).toContain('根因待确认')
    expect(text).not.toContain('Analysis Complete')
    wrapper.unmount()
  })
})
