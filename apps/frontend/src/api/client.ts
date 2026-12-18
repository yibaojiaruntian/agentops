export interface ApiEnvelope<T> {
  code: number
  message: string
  data: T | null
}

export async function apiGet<T>(path: string): Promise<T> {
  const res = await fetch(path)
  const body = (await res.json()) as ApiEnvelope<T>
  if (!res.ok || body.code !== 0) {
    throw new Error(body?.message || 'HTTP ' + res.status)
  }
  return body.data as T
}

export interface HealthData {
  status: string
  service: string
  dbConfigured: boolean
  agentReachable: boolean
  agentBaseUrl: string
}

export const api = {
  health: () => apiGet<HealthData>('/api/health')
}
