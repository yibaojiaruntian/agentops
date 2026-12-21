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

/** 注册请求：inviteCode 存在时加入邀请所属组织，否则创建自己的组织。 */
export interface RegisterPayload {
  username: string
  password: string
  displayName?: string
  email?: string
  inviteCode?: string
  orgName?: string
}

/** 邀请码公开预览（不包含成员等敏感信息）。 */
export interface InvitePreview {
  valid: boolean
  orgId: number | null
  orgName: string | null
  role: OrgRole
  expiresAt?: string | null
}

/** 组织邀请记录（不含明文 code）。 */
export interface OrgInviteView {
  id: number
  orgId: number
  role: OrgRole
  expiresAt: string
  maxUses: number
  usedCount: number
  revoked: boolean
  createdAt: string
}

/** 创建邀请的响应：code 只返回一次。 */
export interface CreatedInviteView extends OrgInviteView {
  code: string
}

/** 接受邀请的结果。 */
export interface AcceptInviteResult {
  orgId: number
  orgName: string
  role: OrgRole
  alreadyMember: boolean
}

export const ROLE_LABELS: Record<OrgRole, string> = {
  admin: '管理员',
  editor: '编辑者',
  viewer: '只读成员'
}
