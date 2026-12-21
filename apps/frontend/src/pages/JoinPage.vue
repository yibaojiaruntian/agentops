<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { api, toMessage } from '@/api/client'
import { useAuthStore } from '@/stores/auth'
import { ROLE_LABELS, type InvitePreview, type OrgRole } from '@/types/auth'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()

const code = computed(() => (typeof route.query.code === 'string' ? route.query.code.trim() : ''))
const loading = ref(false)
const submitting = ref(false)
const error = ref('')
const preview = ref<InvitePreview | null>(null)

const roleLabel = computed(() => {
  const role = preview.value?.role as OrgRole | undefined
  return role ? ROLE_LABELS[role] || role : ''
})

async function loadPreview() {
  if (!code.value) {
    error.value = '缺少邀请码'
    return
  }
  loading.value = true
  error.value = ''
  try {
    preview.value = await api.auth.previewInvite(code.value)
    if (!preview.value.valid) {
      error.value = '邀请已过期、已撤销或已失效，请联系管理员重新获取'
    }
  } catch (e) {
    error.value = toMessage(e)
  } finally {
    loading.value = false
  }
}

function goLogin() {
  const redirect = '/join?code=' + encodeURIComponent(code.value)
  void router.push({ path: '/login', query: { redirect } })
}

async function accept() {
  if (!auth.isAuthenticated) {
    goLogin()
    return
  }
  if (!preview.value?.valid) return
  submitting.value = true
  error.value = ''
  try {
    const result = await auth.acceptInvite(code.value)
    ElMessage.success(result.alreadyMember ? '你已是该组织成员' : '已加入 ' + result.orgName)
    await router.replace('/incidents')
  } catch (e) {
    error.value = toMessage(e)
  } finally {
    submitting.value = false
  }
}

onMounted(loadPreview)
</script>

<template>
  <div class="join-page">
    <div class="join-card">
      <div class="join-brand">
        <div class="join-mark">A</div>
        <div>
          <div class="join-title">AgentOps</div>
          <div class="join-sub">邀请加入</div>
        </div>
      </div>

      <template v-if="loading">
        <p class="join-hint">正在验证邀请…</p>
      </template>

      <template v-else-if="preview && preview.valid">
        <h1 class="join-heading">加入「{{ preview.orgName }}」</h1>
        <p class="join-desc">
          你被邀请以 <b>{{ roleLabel }}</b> 身份加入。加入后可查看事故、拓扑与诊断报告。
        </p>

        <div class="join-org">
          <div class="join-org-icon">运</div>
          <div class="join-org-main">
            <div class="join-org-name">{{ preview.orgName }}</div>
            <div class="join-org-role">{{ preview.role }} · {{ roleLabel }}</div>
          </div>
        </div>

        <div v-if="!auth.isAuthenticated" class="join-account join-account--guest">
          请先登录或注册，再确认加入。
        </div>
        <div v-else class="join-account">
          <div class="join-account-label">当前登录账号</div>
          <div class="join-account-name">{{ auth.user?.displayName || auth.user?.username }}</div>
        </div>

        <el-alert
          v-if="error"
          class="join-error"
          type="error"
          :closable="false"
          show-icon
          :title="error"
        />

        <el-button
          v-if="auth.isAuthenticated"
          class="join-submit"
          type="primary"
          size="large"
          :loading="submitting"
          @click="accept"
        >
          确认加入并进入工作台
        </el-button>
        <el-button v-else class="join-submit" type="primary" size="large" @click="goLogin">
          登录后加入
        </el-button>
        <button type="button" class="join-later" @click="router.replace(auth.isAuthenticated ? '/incidents' : '/login')">
          暂不加入
        </button>
      </template>

      <template v-else>
        <h1 class="join-heading">邀请不可用</h1>
        <p class="join-desc">{{ error || '邀请码不存在或已失效' }}</p>
        <el-button class="join-submit" type="primary" size="large" @click="router.replace('/login')">
          返回登录
        </el-button>
      </template>
    </div>
  </div>
</template>

<style scoped>
.join-page {
  min-height: 100vh;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 32px 20px;
  background: var(--bg);
}
.join-card {
  width: min(460px, 100%);
  padding: 26px 28px 24px;
  border-radius: var(--radius-lg);
  border: 1px solid var(--line);
  background: var(--panel);
  box-shadow: var(--shadow);
}
.join-brand { display: flex; align-items: center; gap: 10px; margin-bottom: 22px; }
.join-mark {
  width: 28px;
  height: 28px;
  border-radius: 8px;
  display: grid;
  place-items: center;
  font-weight: 800;
  font-size: 13px;
  color: var(--on-accent);
  background: var(--accent);
}
.join-title { font-size: 13px; font-weight: 800; color: var(--text); }
.join-sub { font-size: 10.5px; color: var(--text-3); }
.join-heading { margin: 0 0 8px; font-size: 19px; font-weight: 800; color: var(--text); }
.join-desc { margin: 0 0 16px; font-size: 12.5px; line-height: 1.75; color: var(--text-3); }
.join-desc b { color: var(--text-2); }
.join-org {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 10px 12px;
  border-radius: var(--radius);
  border: 1px solid var(--line);
  background: var(--panel-2);
  margin-bottom: 12px;
}
.join-org-icon {
  width: 28px;
  height: 28px;
  border-radius: 7px;
  display: grid;
  place-items: center;
  background: var(--accent-soft);
  color: var(--accent-ink);
  font-weight: 700;
}
.join-org-name { font-size: 12.5px; font-weight: 700; color: var(--text); }
.join-org-role { font-size: 11px; color: var(--text-3); }
.join-account {
  padding: 9px 11px;
  border-radius: var(--radius-sm);
  background: var(--tint);
  border: 1px solid var(--line);
  margin-bottom: 14px;
  font-size: 12px;
  color: var(--text);
}
.join-account-label { font-size: 10.5px; color: var(--text-3); margin-bottom: 3px; }
.join-account--guest { color: var(--warn-ink); font-size: 12px; }
.join-error { margin-bottom: 12px; }
.join-submit { width: 100%; height: 40px; border-radius: var(--radius); font-weight: 650; }
.join-later {
  display: block;
  width: 100%;
  margin-top: 12px;
  background: transparent;
  border: 0;
  color: var(--text-3);
  font-size: 12px;
  cursor: pointer;
  font-family: inherit;
}
.join-later:hover { color: var(--text-2); }
.join-hint { color: var(--text-3); font-size: 12.5px; }
</style>
