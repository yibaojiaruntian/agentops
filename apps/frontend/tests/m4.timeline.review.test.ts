import { afterEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createPinia } from 'pinia'
import ElementPlus from 'element-plus'
import StepsTimeline from '@/components/StepsTimeline.vue'
import ReviewPanel from '@/components/ReviewPanel.vue'
import ReportCard from '@/components/ReportCard.vue'
import EvidenceLedger from '@/components/EvidenceLedger.vue'
import type { DiagnosisReport, DiagnosisStep, EvidenceItem } from '@/types/forensics'
import type { Incident } from '@/types/incident'

const globalMount = {
  global: { plugins: [createPinia(), ElementPlus] },
  attachTo: document.body
}

function step(overrides: Partial<DiagnosisStep> = {}): DiagnosisStep {
  return {
    id: 1,
    round: 1,
    title: '读取指标与日志',
    tool: 'query_metrics',
    summary: '第一行摘要\n第二行摘要',
    evidenceRefs: 'E01,E02',
    origin: 'agent',
    createdAt: '2026-12-19T10:00:00',
    ...overrides
  }
}

function steps(): DiagnosisStep[] {
  return [
    step(),
    step({
      id: 2,
      round: 2,
      title: '检查服务拓扑',
      tool: 'get_topology',
      summary: '确认调用链。',
      evidenceRefs: 'X1',
      origin: 'agent'
    }),
    step({
      id: 3,
      round: 3,
      title: '生成诊断报告',
      tool: null,
      summary: '由历史报告还原的步骤。',
      evidenceRefs: null,
      origin: 'reconstructed'
    })
  ]
}

function incident(overrides: Partial<Incident> = {}): Incident {
  return {
    id: 4,
    title: '订单超时事故',
    severity: 'high',
    urgency: 'medium',
    priority: 'P2',
    serviceName: 'order-service',
    status: 'COMPLETED',
    source: 'webhook',
    fingerprint: 'fp-4',
    summary: null,
    rootCause: null,
    nextSteps: null,
    runbookLink: null,
    startedAt: '2026-12-18 10:00:00',
    resolvedAt: null,
    reviewStatus: 'pending',
    reviewNote: null,
    reviewer: null,
    reviewedAt: null,
    createdAt: '2026-12-18 10:00:00',
    updatedAt: '2026-12-18 10:00:00',
    ...overrides
  }
}

function report(): DiagnosisReport {
  return {
    id: 1,
    incidentId: 1,
    method: 'agent',
    verdict: 'likely',
    confidence: 'moderate',
    rootCauseService: 'product-service',
    faultType: 'cpu',
    explanation: 'product-service 出现 CPU 占用 异常，cpu 指标明显抬升。',
    nextSteps: '扩容 product-service，排查 cpu 与 CPU 占用。',
    model: 'deepseek-chat',
    cost: 0.032433,
    durationMs: 12345,
    evidence: [
      {
        id: 'E01',
        evidenceType: 'trace',
        source: 'traces.json',
        locator: 'product-service | POST /product/stock/deduct',
        observation: 'product-service 自耗时偏高。',
        supports: 'support'
      }
    ],
    ruledOut: [{ item: '慢 SQL（slow_sql）', basis: 'metrics.csv 无抬升。' }],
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
      locator: 'product-service | POST /product/stock/deduct',
      observation: 'product-service 自耗时偏高。',
      supports: 'support'
    },
    {
      id: 'X1',
      evidenceType: 'metric',
      source: 'metrics.csv',
      locator: '慢 SQL（slow_sql）',
      observation: 'metrics.csv 中 p95 无抬升。',
      supports: 'rule_out'
    },
    {
      id: 'N1',
      evidenceType: 'runtime',
      source: 'docker stats',
      locator: '容器 CPU 配额上限',
      observation: '未采集。',
      supports: 'not_obtained'
    }
  ]
}

afterEach(() => {
  vi.useRealTimers()
  vi.unstubAllGlobals()
  document.body.innerHTML = ''
})

describe('StepsTimeline 调查步骤时间线', () => {
  it('渲染步骤标题、命令块、来源标签与证据胶囊', () => {
    const wrapper = mount(StepsTimeline, {
      ...globalMount,
      props: { steps: steps() }
    })
    const text = wrapper.text()

    expect(text).toContain('调查步骤时间线')
    expect(text).toContain('读取指标与日志')
    expect(text).toContain('$ query_metrics')
    expect(text).toContain('实时工具调用')
    expect(text).toContain('由历史报告还原')
    expect(text).toContain('第 1 轮')
    expect(text).toContain('E01')
    expect(text).toContain('E02')
    expect(text).toContain('—')
    expect(wrapper.findAll('.step-item')).toHaveLength(3)
    expect(wrapper.text()).toContain('第 3 / 3 步')
    wrapper.unmount()
  })

  it('无步骤时展示空态文案', () => {
    const wrapper = mount(StepsTimeline, {
      ...globalMount,
      props: { steps: [] }
    })
    expect(wrapper.text()).toContain('该事故尚无调查步骤；完成诊断或导入历史样本后，这里将逐步回放工具调用过程。')
    expect(wrapper.findAll('.step-item')).toHaveLength(0)
    wrapper.unmount()
  })

  it('从头回放只显示 1 步，下一步递增，展开全部恢复', async () => {
    const wrapper = mount(StepsTimeline, {
      ...globalMount,
      props: { steps: steps() }
    })
    const btn = (label: string) => wrapper.findAll('button').find((b) => b.text() === label)

    await btn('从头回放')!.trigger('click')
    expect(wrapper.findAll('.step-item')).toHaveLength(1)
    expect(wrapper.text()).toContain('第 1 / 3 步')

    await btn('下一步')!.trigger('click')
    expect(wrapper.findAll('.step-item')).toHaveLength(2)
    expect(wrapper.text()).toContain('第 2 / 3 步')

    await btn('展开全部')!.trigger('click')
    expect(wrapper.findAll('.step-item')).toHaveLength(3)
    expect(wrapper.text()).toContain('第 3 / 3 步')
    wrapper.unmount()
  })

  it('点击证据胶囊触发 select-evidence', async () => {
    const wrapper = mount(StepsTimeline, {
      ...globalMount,
      props: { steps: steps() }
    })
    const pill = wrapper.find('[data-evidence-ref="E02"]')
    expect(pill.exists()).toBe(true)
    await pill.trigger('click')
    expect(wrapper.emitted('select-evidence')?.[0]).toEqual(['E02'])
    wrapper.unmount()
  })
})

describe('ReviewPanel 人工复核', () => {
  it('无报告时禁用表单并提示', async () => {
    const fetchMock = vi.fn()
    vi.stubGlobal('fetch', fetchMock)

    const wrapper = mount(ReviewPanel, {
      ...globalMount,
      props: { incident: incident(), hasReport: false }
    })
    expect(wrapper.text()).toContain('人工复核')
    expect(wrapper.text()).toContain('尚无诊断报告，完成诊断后可提交人工复核')

    const submitBtn = wrapper.findAll('button').find((b) => b.text().includes('提交复核'))
    expect(submitBtn).toBeTruthy()
    expect(submitBtn!.attributes('disabled')).toBeDefined()
    await submitBtn!.trigger('click')
    await flushPromises()
    expect(fetchMock).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('选择有偏差但不填备注时不发起请求并显示行内错误', async () => {
    const fetchMock = vi.fn()
    vi.stubGlobal('fetch', fetchMock)

    const wrapper = mount(ReviewPanel, {
      ...globalMount,
      props: { incident: incident(), hasReport: true }
    })
    const radios = wrapper.findAll('input[type="radio"]')
    expect(radios.length).toBe(2)
    await radios[1].setValue(true)

    const submitBtn = wrapper.findAll('button').find((b) => b.text().includes('提交复核'))
    await submitBtn!.trigger('click')
    await flushPromises()

    expect(fetchMock).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('有偏差时必须填写备注')
    wrapper.unmount()
  })

  it('填写备注提交 POST /review，成功后 emit submitted 并回显结论', async () => {
    const updated = incident({
      reviewStatus: 'deviated',
      reviewNote: '实际是内存问题',
      reviewer: 'alice',
      reviewedAt: '2026-12-19 10:00:00'
    })
    const fetchMock = vi.fn(async (_url: string, _init?: RequestInit) => ({
      ok: true,
      status: 200,
      json: async () => ({ code: 0, message: 'ok', data: { incident: updated } })
    }))
    vi.stubGlobal('fetch', fetchMock)

    const wrapper = mount(ReviewPanel, {
      ...globalMount,
      props: { incident: incident(), hasReport: true }
    })
    const radios = wrapper.findAll('input[type="radio"]')
    await radios[1].setValue(true)
    await wrapper.find('textarea').setValue('实际是内存问题')
    await wrapper.find('input[placeholder="默认 console"]').setValue('alice')

    const submitBtn = wrapper.findAll('button').find((b) => b.text().includes('提交复核'))
    await submitBtn!.trigger('click')
    await flushPromises()

    expect(fetchMock).toHaveBeenCalledTimes(1)
    const [url, init] = fetchMock.mock.calls[0]
    expect(String(url)).toBe('/api/incidents/4/review')
    expect((init as RequestInit).method).toBe('POST')
    expect(JSON.parse(String((init as RequestInit).body))).toEqual({
      decision: 'deviated',
      note: '实际是内存问题',
      reviewer: 'alice'
    })

    const submitted = wrapper.emitted('submitted')
    expect(submitted).toBeTruthy()
    expect((submitted![0][0] as Incident).reviewStatus).toBe('deviated')
    expect(wrapper.text()).toContain('有偏差')
    expect(wrapper.text()).toContain('实际是内存问题')
    expect(wrapper.text()).toContain('alice')
    expect(wrapper.text()).toContain('2026-12-19 10:00:00')
    wrapper.unmount()
  })

  it('后端 400 错误时展示 el-alert 错误文案', async () => {
    const fetchMock = vi.fn(async () => ({
      ok: false,
      status: 400,
      json: async () => ({ code: 40001, message: '事故尚无诊断报告，无法复核', data: null })
    }))
    vi.stubGlobal('fetch', fetchMock)

    const wrapper = mount(ReviewPanel, {
      ...globalMount,
      props: { incident: incident(), hasReport: true }
    })
    const submitBtn = wrapper.findAll('button').find((b) => b.text().includes('提交复核'))
    await submitBtn!.trigger('click')
    await flushPromises()

    expect(fetchMock).toHaveBeenCalledTimes(1)
    expect(wrapper.text()).toContain('事故尚无诊断报告，无法复核')
    expect(wrapper.find('.el-alert').exists()).toBe(true)
    wrapper.unmount()
  })
})

describe('ReportCard 术语高亮与证据联动', () => {
  it('高亮 explanation 中的根因服务与故障类型中文名/原值', () => {
    const wrapper = mount(ReportCard, {
      ...globalMount,
      props: { report: report() }
    })
    const svcHits = wrapper.findAll('.hl-svc').map((n) => n.text())
    const termHits = wrapper.findAll('.hl-term').map((n) => n.text())

    expect(svcHits).toContain('product-service')
    expect(termHits).toContain('CPU 占用')
    expect(termHits).toContain('cpu')
    expect(wrapper.text()).toContain('product-service 出现 CPU 占用 异常，cpu 指标明显抬升。')
    wrapper.unmount()
  })

  it('点击证据编号胶囊触发 select-evidence', async () => {
    const wrapper = mount(ReportCard, {
      ...globalMount,
      props: { report: report() }
    })
    expect(wrapper.find('[data-evidence-ref="E01"]').exists()).toBe(true)
    expect(wrapper.find('[data-evidence-ref="X1"]').exists()).toBe(true)
    expect(wrapper.find('[data-evidence-ref="N1"]').exists()).toBe(true)

    await wrapper.find('[data-evidence-ref="X1"]').trigger('click')
    expect(wrapper.emitted('select-evidence')?.[0]).toEqual(['X1'])
    wrapper.unmount()
  })
})

describe('EvidenceLedger 高亮联动', () => {
  it('highlightId 对应条目带 is-active 与 data-active', () => {
    const wrapper = mount(EvidenceLedger, {
      ...globalMount,
      props: { evidence: evidence(), report: null, highlightId: 'X1' }
    })
    const target = wrapper.find('[data-evidence-id="X1"]')
    expect(target.exists()).toBe(true)
    expect(target.classes()).toContain('is-active')
    expect(target.attributes('data-active')).toBe('true')

    const other = wrapper.find('[data-evidence-id="E01"]')
    expect(other.classes()).not.toContain('is-active')
    expect(other.attributes('data-active')).toBeUndefined()
    wrapper.unmount()
  })

  it('无 highlightId 时行为不变', () => {
    const wrapper = mount(EvidenceLedger, {
      ...globalMount,
      props: { evidence: evidence(), report: null }
    })
    expect(wrapper.findAll('.ev.is-active')).toHaveLength(0)
    expect(wrapper.findAll('[data-evidence-id]')).toHaveLength(3)
    wrapper.unmount()
  })
})
