/** 诊断任务视图：与后端 Dto.TaskView 字段一致。 */

export type DiagnosisMethod = 'rule' | 'llm' | 'agent'

export interface DiagnosisTaskView {
  id: number
  incidentId: number
  method: string
  status: string
  externalRef: string | null
  error: string | null
  createdAt: string | null
  updatedAt: string | null
}
