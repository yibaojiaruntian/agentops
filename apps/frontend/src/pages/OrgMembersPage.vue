<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { api, toMessage } from '@/api/client'
import { useAuthStore } from '@/stores/auth'
import { ROLE_LABELS, type OrgInviteView, type OrgMemberView, type OrgRole } from '@/types/auth'

const auth = useAuthStore()
const members = ref<OrgMemberView[]>([])
const invites = ref<OrgInviteView[]>([])
const loading = ref(false)
const error = ref('')
const saving = ref(false)

const addForm = reactive({ username: '', role: 'viewer' as OrgRole })
const inviteForm = reactive({ role: 'viewer' as OrgRole, expiresInDays: 7 })
const creatingInvite = ref(false)
const createdInvite = ref<{ code: string; link: string; role: OrgRole; expiresAt: string } | null>(null)
const newOrgName = ref('')
const creatingOrg = ref(false)

const org = computed(() => auth.currentOrg)
const canManage = computed(() => auth.isAdmin)

async function load() {
  if (!org.value) return
  loading.value = true
  error.value = ''
  try {
    members.value = await api.auth.members(org.value.id)
    if (auth.isAdmin) {
      invites.value = await api.auth.invites(org.value.id)
    } else {
      invites.value = []
    }
  } catch (e) {
    error.value = toMessage(e)
    members.value = []
    invites.value = []
  } finally {
    loading.value = false
  }
}

async function createInvite() {
  if (!org.value) return
  creatingInvite.value = true
  try {
    const created = await api.auth.createInvite(org.value.id, inviteForm.role, inviteForm.expiresInDays)
    const link = window.location.origin + '/join?code=' + encodeURIComponent(created.code)
    createdInvite.value = { code: created.code, link, role: created.role, expiresAt: created.expiresAt }
    ElMessage.success('邀请已生成')
    await load()
  } catch (e) {
    ElMessage.error(toMessage(e))
  } finally {
    creatingInvite.value = false
  }
}

async function copyInviteLink(link: string) {
  try {
    await navigator.clipboard.writeText(link)
    ElMessage.success('邀请链接已复制')
  } catch {
    ElMessage.warning('复制失败，请手动复制：' + link)
  }
}

async function revokeInvite(invite: OrgInviteView) {
  if (!org.value) return
  try {
    await ElMessageBox.confirm('撤销后该邀请码将立即失效，确认撤销？', '撤销邀请', {
      type: 'warning',
      confirmButtonText: '撤销',
      cancelButtonText: '取消'
    })
  } catch {
    return
  }
  try {
    await api.auth.revokeInvite(org.value.id, invite.id)
    ElMessage.success('邀请已撤销')
    await load()
  } catch (e) {
    ElMessage.error(toMessage(e))
  }
}

function inviteStatus(invite: OrgInviteView): string {
  if (invite.revoked) return '已撤销'
  if (invite.expiresAt && new Date(invite.expiresAt) < new Date()) return '已过期'
  return '有效'
}

async function addMember() {
  if (!org.value) return
  if (!addForm.username.trim()) {
    ElMessage.warning('请输入要添加的用户名')
    return
  }
  saving.value = true
  try {
    await api.auth.addMember(org.value.id, addForm.username.trim(), addForm.role)
    ElMessage.success('成员已添加')
    addForm.username = ''
    addForm.role = 'viewer'
    await load()
  } catch (e) {
    ElMessage.error(toMessage(e))
  } finally {
    saving.value = false
  }
}

async function changeRole(member: OrgMemberView, role: OrgRole) {
  if (!org.value || member.role === role) return
  try {
    await api.auth.updateMemberRole(org.value.id, member.userId, role)
    member.role = role
    ElMessage.success('角色已更新')
  } catch (e) {
    ElMessage.error(toMessage(e))
    await load()
  }
}

async function removeMember(member: OrgMemberView) {
  if (!org.value) return
  try {
    await ElMessageBox.confirm(`确认将 ${member.username} 移出组织？`, '移除成员', {
      type: 'warning',
      confirmButtonText: '移除',
      cancelButtonText: '取消'
    })
  } catch {
    return
  }
  try {
    await api.auth.removeMember(org.value.id, member.userId)
    ElMessage.success('成员已移除')
    await load()
  } catch (e) {
    ElMessage.error(toMessage(e))
  }
}

async function createOrg() {
  if (!newOrgName.value.trim()) {
    ElMessage.warning('请输入组织名称')
    return
  }
  creatingOrg.value = true
  try {
    const created = await api.auth.createOrg(newOrgName.value.trim())
    await auth.fetchMe()
    auth.switchOrg(created.id)
    newOrgName.value = ''
    ElMessage.success('组织已创建')
    await load()
  } catch (e) {
    ElMessage.error(toMessage(e))
  } finally {
    creatingOrg.value = false
  }
}

function roleTagType(role: OrgRole) {
  return role === 'admin' ? 'danger' : role === 'editor' ? 'warning' : 'info'
}

onMounted(load)
watch(() => auth.currentOrg?.id, load)
</script>

<template>
  <div class="org-page">
    <div class="page-head">
      <div>
        <h2>组织与成员</h2>
        <p>当前组织：<strong>{{ org?.name || '未选择' }}</strong>，你的角色：{{ org ? ROLE_LABELS[org.role] : '-' }}</p>
      </div>
      <el-button :loading="loading" @click="load">刷新</el-button>
    </div>

    <el-alert v-if="error" class="mb-12" type="error" :closable="false" show-icon :title="error" />

    <el-card shadow="never" class="mb-12">
      <template #header>创建新组织</template>
      <div class="inline-form">
        <el-input v-model="newOrgName" placeholder="组织名称，如：运维一组" style="max-width: 280px" />
        <el-button type="primary" :loading="creatingOrg" @click="createOrg">创建并切换</el-button>
        <span class="hint">创建后你将成为该组织管理员，并自动初始化连接器与拓扑</span>
      </div>
    </el-card>

    <el-card shadow="never" class="mb-12">
      <template #header>添加成员</template>
      <div class="inline-form">
        <el-input v-model="addForm.username" placeholder="已注册用户的用户名" style="max-width: 220px" :disabled="!canManage" />
        <el-select v-model="addForm.role" style="width: 140px" :disabled="!canManage">
          <el-option label="管理员 admin" value="admin" />
          <el-option label="编辑者 editor" value="editor" />
          <el-option label="只读成员 viewer" value="viewer" />
        </el-select>
        <el-button type="primary" :loading="saving" :disabled="!canManage" @click="addMember">添加</el-button>
        <span v-if="!canManage" class="hint">仅组织 admin 可管理成员</span>
      </div>
    </el-card>

    <el-card v-if="canManage" shadow="never" class="mb-12">
      <template #header>邀请成员</template>
      <div class="inline-form">
        <el-select v-model="inviteForm.role" style="width: 140px">
          <el-option label="只读成员 viewer" value="viewer" />
          <el-option label="编辑者 editor" value="editor" />
          <el-option label="管理员 admin" value="admin" />
        </el-select>
        <el-select v-model="inviteForm.expiresInDays" style="width: 120px">
          <el-option label="7 天有效" :value="7" />
          <el-option label="1 天有效" :value="1" />
          <el-option label="30 天有效" :value="30" />
        </el-select>
        <el-button type="primary" :loading="creatingInvite" @click="createInvite">生成邀请</el-button>
        <span class="hint">生成邀请码与链接，发给同事在注册时填写或直接打开链接加入</span>
      </div>
      <div v-if="createdInvite" class="invite-result">
        <div class="invite-result-row">
          <span class="invite-result-label">邀请码</span>
          <code class="invite-code">{{ createdInvite.code }}</code>
          <span class="hint">以 {{ ROLE_LABELS[createdInvite.role] || createdInvite.role }} 加入 · 有效期至 {{ createdInvite.expiresAt }}</span>
        </div>
        <div class="invite-result-row">
          <span class="invite-result-label">邀请链接</span>
          <code class="invite-link">{{ createdInvite.link }}</code>
          <el-button size="small" @click="copyInviteLink(createdInvite.link)">复制链接</el-button>
        </div>
        <div class="hint">邀请码明文只显示这一次，关闭后无法再次查看，需要时请重新生成。</div>
      </div>
      <el-table v-if="invites.length" :data="invites" size="small" class="invite-table">
        <el-table-column label="角色" width="130">
          <template #default="{ row }">{{ ROLE_LABELS[row.role as OrgRole] || row.role }}</template>
        </el-table-column>
        <el-table-column prop="expiresAt" label="有效期至" min-width="170" />
        <el-table-column label="已用 / 上限" width="120">
          <template #default="{ row }">{{ row.usedCount }} / {{ row.maxUses === 0 ? '不限' : row.maxUses }}</template>
        </el-table-column>
        <el-table-column label="状态" width="100">
          <template #default="{ row }">
            <el-tag size="small" :type="inviteStatus(row) === '有效' ? 'success' : 'info'">{{ inviteStatus(row) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="100">
          <template #default="{ row }">
            <el-button size="small" type="danger" link :disabled="row.revoked" @click="revokeInvite(row)">撤销</el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-card>

    <el-card shadow="never">
      <template #header>成员列表（{{ members.length }}）</template>
      <el-table v-loading="loading" :data="members" empty-text="暂无成员">
        <el-table-column prop="username" label="用户名" min-width="140" />
        <el-table-column prop="displayName" label="显示名称" min-width="140" />
        <el-table-column label="角色" width="200">
          <template #default="{ row }">
            <el-select
              v-if="canManage"
              :model-value="row.role"
              size="small"
              style="width: 130px"
              @change="(v: OrgRole) => changeRole(row, v)"
            >
              <el-option label="管理员 admin" value="admin" />
              <el-option label="编辑者 editor" value="editor" />
              <el-option label="只读成员 viewer" value="viewer" />
            </el-select>
            <el-tag v-else size="small" :type="roleTagType(row.role)">{{ ROLE_LABELS[row.role as OrgRole] || row.role }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="joinedAt" label="加入时间" min-width="170" />
        <el-table-column label="操作" width="100">
          <template #default="{ row }">
            <el-button size="small" type="danger" link :disabled="!canManage" @click="removeMember(row)">移除</el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-card>
  </div>
</template>

<style scoped>
.org-page { max-width: 980px; }
.page-head { display: flex; align-items: flex-start; justify-content: space-between; margin-bottom: 14px; }
.page-head h2 { margin: 0 0 4px; font-size: 16px; }
.page-head p { margin: 0; color: var(--muted); font-size: 12.5px; }
.inline-form { display: flex; flex-wrap: wrap; align-items: center; gap: 10px; }
.hint { color: var(--muted); font-size: 12px; }
.mb-12 { margin-bottom: 12px; }
.invite-result {
  margin-top: 12px;
  padding: 10px 12px;
  border-radius: 10px;
  border: 1px dashed rgba(56, 189, 248, 0.3);
  background: rgba(56, 189, 248, 0.05);
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.invite-result-row {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.invite-result-label {
  font-size: 12px;
  color: var(--muted);
  min-width: 64px;
}
.invite-code {
  font-family: var(--mono);
  font-size: 13px;
  font-weight: 700;
  color: var(--cyan);
  letter-spacing: 1px;
}
.invite-link {
  font-family: var(--mono);
  font-size: 11.5px;
  color: var(--text);
  word-break: break-all;
  flex: 1;
  min-width: 200px;
}
.invite-table {
  margin-top: 12px;
}
</style>
