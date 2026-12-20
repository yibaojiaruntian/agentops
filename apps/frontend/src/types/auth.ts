export type OrgRole = 'admin' | 'editor' | 'viewer'

export interface AuthUser {
  id: number
  username: string
  displayName: string
  email?: string
  enabled?: boolean
  createdAt?: string
}

export interface OrgView {
  id: number
  name: string
  slug?: string
  role: OrgRole
  owner?: boolean
}

export interface LoginResult {
  token: string
  user: AuthUser
  orgs: OrgView[]
  currentOrg: OrgView | null
}

export interface MeResult {
  user: AuthUser
  orgs: OrgView[]
  currentOrg: OrgView | null
}

export interface OrgMemberView {
  userId: number
  username: string
  displayName: string
  role: OrgRole
  enabled?: boolean
  joinedAt?: string
}

export const ROLE_LABELS: Record<OrgRole, string> = {
  admin: '管理员',
  editor: '编辑者',
  viewer: '只读成员'
}
