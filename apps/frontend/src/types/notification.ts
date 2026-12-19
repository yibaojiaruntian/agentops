/** 通知记录：与后端 notification 表 / NotificationView 字段一致，不包含 Webhook 地址或应用密钥。 */

export const NOTIFICATION_CHANNELS = ['feishu', 'mock'] as const
export type NotificationChannel = (typeof NOTIFICATION_CHANNELS)[number]

export const NOTIFICATION_STATUSES = ['sent', 'failed', 'mock'] as const
export type NotificationStatus = (typeof NOTIFICATION_STATUSES)[number]

export interface NotificationRecord {
  id: number
  incidentId: number
  channel: NotificationChannel | (string & {})
  receiver: string
  title: string
  content: string
  status: NotificationStatus | (string & {})
  sentAt: string | null
}

export interface NotificationListResult {
  notifications: NotificationRecord[]
}

export const NOTIFICATION_CHANNEL_LABELS: Record<string, string> = {
  feishu: '飞书',
  mock: 'Mock'
}

export const NOTIFICATION_STATUS_LABELS: Record<string, string> = {
  sent: '已发送',
  failed: '发送失败',
  mock: '未真实发送'
}
