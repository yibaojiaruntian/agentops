<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { api, toMessage } from '@/api/client'
import { useAuthStore } from '@/stores/auth'
import { ROLE_LABELS, type OrgMemberView, type OrgRole } from '@/types/auth'

const auth = useAuthStore()
const members = ref<OrgMemberView[]>([])
const loading = ref(false)
const error = ref('')
const saving = ref(false)

const addForm = reactive({ username: '', role: 'viewer' as OrgRole })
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
  } catch (e) {
    error.value = toMessage(e)
    members.value = []
  } finally {
    loading.value = false
  }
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
</style>
