<script setup lang="ts">
import { computed, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { useAuthStore } from '@/stores/auth'
import { api, toMessage } from '@/api/client'
import type { InvitePreview } from '@/types/auth'

const router = useRouter()
const route = useRoute()
const auth = useAuthStore()

const mode = ref<'login' | 'register'>('login')
const loading = ref(false)
const error = ref('')
const formRef = ref()

const loginForm = reactive({ username: '', password: '' })
const registerForm = reactive({
  username: '',
  displayName: '',
  password: '',
  confirm: '',
  joinMode: 'create' as 'create' | 'join',
  orgName: '',
  inviteCode: ''
})
const invitePreview = ref<InvitePreview | null>(null)
const inviteError = ref('')
const inviteLoading = ref(false)

async function checkInvite() {
  inviteError.value = ''
  invitePreview.value = null
  const code = registerForm.inviteCode.trim()
  if (!code) {
    inviteError.value = '请输入邀请码'
    return
  }
  inviteLoading.value = true
  try {
    const preview = await api.auth.previewInvite(code)
    if (!preview.valid) {
      inviteError.value = '邀请码已过期或已失效'
      return
    }
    invitePreview.value = preview
  } catch (e) {
    inviteError.value = toMessage(e)
  } finally {
    inviteLoading.value = false
  }
}

const loginRules = {
  username: [{ required: true, message: '请输入用户名', trigger: 'blur' }],
  password: [{ required: true, message: '请输入密码', trigger: 'blur' }]
}
const registerRules = {
  username: [
    { required: true, message: '请输入用户名', trigger: 'blur' },
    { pattern: /^[A-Za-z0-9_-]{3,64}$/, message: '3-64 位字母、数字、下划线或连字符', trigger: 'blur' }
  ],
  password: [
    { required: true, message: '请输入密码', trigger: 'blur' },
    { min: 8, message: '密码至少 8 位', trigger: 'blur' }
  ],
  confirm: [
    { required: true, message: '请再次输入密码', trigger: 'blur' },
    {
      validator: (_: unknown, value: string, cb: (e?: Error) => void) => {
        if (value !== registerForm.password) cb(new Error('两次输入的密码不一致'))
        else cb()
      },
      trigger: 'blur'
    }
  ]
}

const title = computed(() => (mode.value === 'login' ? '欢迎回来' : '创建账号'))
const subtitle = computed(() =>
  mode.value === 'login'
    ? '登录后进入智能运维诊断工作台'
    : registerForm.joinMode === 'join'
      ? '使用管理员提供的邀请码加入已有组织'
      : '创建自己的组织并自动成为组织管理员'
)

function redirectTarget(): string {
  const raw = typeof route.query.redirect === 'string' ? route.query.redirect : ''
  return raw.startsWith('/') && !raw.startsWith('//') ? raw : '/incidents'
}

async function submit() {
  error.value = ''
  try {
    await formRef.value?.validate()
  } catch {
    return
  }
  loading.value = true
  try {
    if (mode.value === 'login') {
      await auth.login(loginForm.username.trim(), loginForm.password)
    } else {
      const joining = registerForm.joinMode === 'join'
      if (joining && !registerForm.inviteCode.trim()) {
        error.value = '请输入邀请码'
        loading.value = false
        return
      }
      await auth.register({
        username: registerForm.username.trim(),
        password: registerForm.password,
        displayName: registerForm.displayName.trim() || undefined,
        inviteCode: joining ? registerForm.inviteCode.trim() : undefined,
        orgName: joining ? undefined : registerForm.orgName.trim() || undefined
      })
    }
    ElMessage.success(mode.value === 'login' ? '登录成功' : '注册成功')
    await router.replace(redirectTarget())
  } catch (e) {
    error.value = toMessage(e)
  } finally {
    loading.value = false
  }
}

function switchMode(next: 'login' | 'register') {
  mode.value = next
  error.value = ''
  inviteError.value = ''
  formRef.value?.clearValidate?.()
}

// 支持通过 /login?invite=CODE 预填邀请码并切到注册/加入（组件测试无 router 时跳过）
const inviteParam = route?.query?.invite
if (typeof inviteParam === 'string' && inviteParam.trim()) {
  registerForm.joinMode = 'join'
  registerForm.inviteCode = inviteParam.trim()
  mode.value = 'register'
  void checkInvite()
}
</script>

<template>
  <div class="login-page">
    <div class="login-glow login-glow-a"></div>
    <div class="login-glow login-glow-b"></div>

    <div class="login-shell">
      <section class="brand-panel">
        <div class="brand-top">
          <div class="brand-mark">A</div>
          <div>
            <div class="brand-title">AgentOps</div>
            <div class="brand-sub">智能运维诊断系统</div>
          </div>
        </div>

        <div class="brand-copy">
          <div class="brand-eyebrow">LLM-powered AIOps</div>
          <h1>让每一次故障<br /><span>有据可查</span></h1>
          <p>从告警接入、服务拓扑、工具取证到诊断报告，把运维排查变成一条可回溯的证据链。</p>
        </div>

        <ul class="brand-points">
          <li>
            <span class="point-dot"></span>
            <div>
              <strong>告警驱动的事故闭环</strong>
              <small>Alertmanager 推送 → 事故合并 → 诊断任务 → 报告复核</small>
            </div>
          </li>
          <li>
            <span class="point-dot"></span>
            <div>
              <strong>多数据源工具取证</strong>
              <small>Prometheus 指标、实时日志、调用链、容器状态与部署历史</small>
            </div>
          </li>
          <li>
            <span class="point-dot"></span>
            <div>
              <strong>组织隔离与角色协作</strong>
              <small>组织内 admin / editor / viewer 分工，数据按组织隔离</small>
            </div>
          </li>
        </ul>

        <div class="brand-foot">
          <span class="pulse"></span>
          <span>证据账本 · 规则基线 · 工具增强 Agent</span>
        </div>
      </section>

      <section class="form-panel">
        <div class="form-card">
          <div class="mode-tabs">
            <button
              type="button"
              class="mode-tab"
              :class="{ active: mode === 'login' }"
              @click="switchMode('login')"
            >
              登录
            </button>
            <button
              type="button"
              class="mode-tab"
              :class="{ active: mode === 'register' }"
              @click="switchMode('register')"
            >
              注册
            </button>
            <span class="mode-slider" :class="mode"></span>
          </div>

          <h2 class="form-title">{{ title }}</h2>
          <p class="form-subtitle">{{ subtitle }}</p>

          <el-alert
            v-if="error"
            class="form-error"
            type="error"
            :closable="false"
            show-icon
            :title="error"
          />

          <el-form
            v-if="mode === 'login'"
            ref="formRef"
            :model="loginForm"
            :rules="loginRules"
            label-position="top"
            class="auth-form"
            @submit.prevent="submit"
          >
            <el-form-item label="用户名" prop="username">
              <el-input
                v-model="loginForm.username"
                size="large"
                placeholder="请输入用户名"
                autocomplete="username"
                :prefix-icon="undefined"
              />
            </el-form-item>
            <el-form-item label="密码" prop="password">
              <el-input
                v-model="loginForm.password"
                size="large"
                type="password"
                show-password
                placeholder="请输入密码"
                autocomplete="current-password"
                @keyup.enter="submit"
              />
            </el-form-item>
            <el-button
              class="submit-btn"
              type="primary"
              size="large"
              :loading="loading"
              native-type="submit"
              @click="submit"
            >
              {{ loading ? '登录中…' : '登录工作台' }}
            </el-button>
          </el-form>

          <el-form
            v-else
            ref="formRef"
            :model="registerForm"
            :rules="registerRules"
            label-position="top"
            class="auth-form"
            @submit.prevent="submit"
          >
            <div class="join-mode-switch">
              <button
                type="button"
                class="join-mode-btn"
                :class="{ active: registerForm.joinMode === 'create' }"
                @click="registerForm.joinMode = 'create'"
              >
                创建新组织
              </button>
              <button
                type="button"
                class="join-mode-btn"
                :class="{ active: registerForm.joinMode === 'join' }"
                @click="registerForm.joinMode = 'join'"
              >
                加入已有组织
              </button>
            </div>

            <el-form-item v-if="registerForm.joinMode === 'join'" label="邀请码" prop="inviteCode">
              <div class="invite-row">
                <el-input
                  v-model="registerForm.inviteCode"
                  size="large"
                  placeholder="例如 AOP-7F3K-92QD"
                  @keyup.enter="checkInvite"
                />
                <el-button :loading="inviteLoading" @click="checkInvite">验证</el-button>
              </div>
              <div v-if="inviteError" class="invite-error">{{ inviteError }}</div>
              <div v-if="invitePreview" class="invite-preview">
                <div class="invite-preview-name">{{ invitePreview.orgName }}</div>
                <div class="invite-preview-role">以 {{ invitePreview.role }} 加入</div>
              </div>
            </el-form-item>

            <el-form-item v-if="registerForm.joinMode === 'create'" label="组织名称（可选）" prop="orgName">
              <el-input
                v-model="registerForm.orgName"
                size="large"
                placeholder="例如：运维一组；留空则使用「用户名 的组织」"
              />
            </el-form-item>

            <el-form-item label="用户名" prop="username">
              <el-input
                v-model="registerForm.username"
                size="large"
                placeholder="3-64 位字母、数字、下划线或连字符"
                autocomplete="username"
              />
            </el-form-item>
            <el-form-item label="显示名称（可选）" prop="displayName">
              <el-input v-model="registerForm.displayName" size="large" placeholder="例如：值班工程师" />
            </el-form-item>
            <el-form-item label="密码" prop="password">
              <el-input
                v-model="registerForm.password"
                size="large"
                type="password"
                show-password
                placeholder="至少 8 位"
                autocomplete="new-password"
              />
            </el-form-item>
            <el-form-item label="确认密码" prop="confirm">
              <el-input
                v-model="registerForm.confirm"
                size="large"
                type="password"
                show-password
                placeholder="再次输入密码"
                autocomplete="new-password"
                @keyup.enter="submit"
              />
            </el-form-item>
            <el-button
              class="submit-btn"
              type="primary"
              size="large"
              :loading="loading"
              native-type="submit"
              @click="submit"
            >
              {{ loading ? '注册中…' : '注册并进入工作台' }}
            </el-button>
          </el-form>

          <div class="form-switch">
            <template v-if="mode === 'login'">
              还没有账号？<a href="#" @click.prevent="switchMode('register')">立即注册</a>
            </template>
            <template v-else>
              已有账号？<a href="#" @click.prevent="switchMode('login')">返回登录</a>
            </template>
          </div>
        </div>
        <div class="form-copyright">AgentOps · 基于大语言模型的智能运维诊断系统</div>
      </section>
    </div>
  </div>
</template>

<style scoped>
.login-page {
  position: relative;
  min-height: 100vh;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 32px 20px;
  background:
    radial-gradient(circle at 12% 18%, rgba(56, 189, 248, 0.16), transparent 42%),
    radial-gradient(circle at 86% 82%, rgba(99, 102, 241, 0.14), transparent 44%),
    #070d18;
  overflow: hidden;
}
.login-glow {
  position: absolute;
  border-radius: 50%;
  filter: blur(90px);
  opacity: 0.45;
  pointer-events: none;
}
.login-glow-a {
  width: 420px;
  height: 420px;
  background: rgba(56, 189, 248, 0.22);
  top: -140px;
  left: -120px;
}
.login-glow-b {
  width: 460px;
  height: 460px;
  background: rgba(129, 140, 248, 0.18);
  bottom: -180px;
  right: -140px;
}
.login-shell {
  position: relative;
  z-index: 1;
  width: min(1040px, 100%);
  min-height: 620px;
  display: grid;
  grid-template-columns: 1.08fr 1fr;
  border: 1px solid rgba(56, 189, 248, 0.18);
  border-radius: 22px;
  overflow: hidden;
  background: rgba(12, 21, 36, 0.86);
  box-shadow: 0 30px 80px rgba(0, 0, 0, 0.55), inset 0 1px 0 rgba(255, 255, 255, 0.04);
  backdrop-filter: blur(18px);
}
.brand-panel {
  position: relative;
  display: flex;
  flex-direction: column;
  padding: 34px 36px 28px;
  background:
    linear-gradient(155deg, rgba(14, 30, 52, 0.96) 0%, rgba(10, 20, 36, 0.96) 55%, rgba(14, 24, 46, 0.98) 100%);
  border-right: 1px solid rgba(56, 189, 248, 0.12);
  overflow: hidden;
}
.brand-panel::before {
  content: '';
  position: absolute;
  inset: 0;
  background-image:
    linear-gradient(rgba(56, 189, 248, 0.06) 1px, transparent 1px),
    linear-gradient(90deg, rgba(56, 189, 248, 0.06) 1px, transparent 1px);
  background-size: 36px 36px;
  mask-image: linear-gradient(180deg, rgba(0, 0, 0, 0.75), transparent 78%);
  pointer-events: none;
}
.brand-top {
  position: relative;
  display: flex;
  align-items: center;
  gap: 12px;
}
.brand-mark {
  width: 40px;
  height: 40px;
  border-radius: 12px;
  display: flex;
  align-items: center;
  justify-content: center;
  font-weight: 800;
  font-size: 18px;
  color: #04111f;
  background: linear-gradient(135deg, #38bdf8, #818cf8);
  box-shadow: 0 6px 20px rgba(56, 189, 248, 0.35);
}
.brand-title {
  font-size: 17px;
  font-weight: 750;
  letter-spacing: 0.3px;
}
.brand-sub {
  font-size: 11.5px;
  color: #8498b1;
}
.brand-copy {
  position: relative;
  margin-top: 54px;
}
.brand-eyebrow {
  display: inline-block;
  font-size: 11px;
  letter-spacing: 1.6px;
  text-transform: uppercase;
  color: #38bdf8;
  padding: 4px 10px;
  border: 1px solid rgba(56, 189, 248, 0.3);
  border-radius: 999px;
  background: rgba(56, 189, 248, 0.08);
}
.brand-copy h1 {
  margin: 18px 0 12px;
  font-size: 34px;
  line-height: 1.28;
  font-weight: 760;
  letter-spacing: 0.5px;
  color: #eaf3ff;
}
.brand-copy h1 span {
  background: linear-gradient(90deg, #38bdf8, #a5b4fc);
  -webkit-background-clip: text;
  background-clip: text;
  color: transparent;
}
.brand-copy p {
  margin: 0;
  max-width: 380px;
  font-size: 13px;
  line-height: 1.8;
  color: #94a8c2;
}
.brand-points {
  position: relative;
  list-style: none;
  margin: 36px 0 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 16px;
}
.brand-points li {
  display: flex;
  gap: 12px;
  align-items: flex-start;
}
.point-dot {
  flex: none;
  width: 8px;
  height: 8px;
  margin-top: 5px;
  border-radius: 50%;
  background: #38bdf8;
  box-shadow: 0 0 0 4px rgba(56, 189, 248, 0.14);
}
.brand-points strong {
  display: block;
  font-size: 13px;
  font-weight: 650;
  color: #dce7f5;
}
.brand-points small {
  display: block;
  margin-top: 3px;
  font-size: 11.5px;
  line-height: 1.6;
  color: #7f93ad;
}
.brand-foot {
  position: relative;
  margin-top: auto;
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 11px;
  color: #6f839d;
}
.pulse {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: #10b981;
  box-shadow: 0 0 0 0 rgba(16, 185, 129, 0.5);
  animation: pulse 2.2s infinite;
}
@keyframes pulse {
  0% { box-shadow: 0 0 0 0 rgba(16, 185, 129, 0.45); }
  70% { box-shadow: 0 0 0 7px rgba(16, 185, 129, 0); }
  100% { box-shadow: 0 0 0 0 rgba(16, 185, 129, 0); }
}
.form-panel {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  padding: 40px 44px 26px;
  background: linear-gradient(180deg, rgba(16, 27, 43, 0.9), rgba(10, 18, 31, 0.96));
}
.form-card {
  width: 100%;
  max-width: 360px;
}
.mode-tabs {
  position: relative;
  display: grid;
  grid-template-columns: 1fr 1fr;
  padding: 4px;
  border-radius: 12px;
  background: rgba(7, 13, 24, 0.7);
  border: 1px solid rgba(56, 189, 248, 0.14);
  margin-bottom: 26px;
}
.mode-tab {
  position: relative;
  z-index: 1;
  border: none;
  background: transparent;
  padding: 9px 0;
  font-size: 13px;
  font-weight: 600;
  color: #7f93ad;
  cursor: pointer;
  transition: color 0.2s;
}
.mode-tab.active {
  color: #eaf3ff;
}
.mode-slider {
  position: absolute;
  top: 4px;
  bottom: 4px;
  left: 4px;
  width: calc(50% - 4px);
  border-radius: 9px;
  background: linear-gradient(135deg, rgba(56, 189, 248, 0.24), rgba(129, 140, 248, 0.2));
  border: 1px solid rgba(56, 189, 248, 0.32);
  transition: transform 0.25s ease;
}
.mode-slider.register {
  transform: translateX(100%);
}
.form-title {
  margin: 0 0 6px;
  font-size: 23px;
  font-weight: 720;
  color: #eaf3ff;
}
.form-subtitle {
  margin: 0 0 22px;
  font-size: 12.5px;
  color: #8498b1;
}
.form-error {
  margin-bottom: 16px;
  border-radius: 10px;
}
.auth-form :deep(.el-form-item) {
  margin-bottom: 18px;
}
.auth-form :deep(.el-form-item__label) {
  color: #9fb2c9;
  font-size: 12.5px;
  padding-bottom: 4px;
}
.auth-form :deep(.el-input__wrapper) {
  background: rgba(7, 13, 24, 0.7);
  box-shadow: 0 0 0 1px rgba(56, 189, 248, 0.16) inset;
  border-radius: 10px;
  padding: 2px 12px;
  transition: box-shadow 0.2s;
}
.auth-form :deep(.el-input__wrapper:hover) {
  box-shadow: 0 0 0 1px rgba(56, 189, 248, 0.32) inset;
}
.auth-form :deep(.el-input__wrapper.is-focus) {
  box-shadow: 0 0 0 1px #38bdf8 inset, 0 0 0 3px rgba(56, 189, 248, 0.14);
}
.auth-form :deep(.el-input__inner) {
  color: #eaf3ff;
  font-size: 13.5px;
}
.auth-form :deep(.el-input__inner::placeholder) {
  color: #5f7390;
}
.submit-btn {
  width: 100%;
  margin-top: 6px;
  height: 44px;
  border-radius: 11px;
  border: none;
  font-size: 14px;
  font-weight: 650;
  letter-spacing: 0.4px;
  background: linear-gradient(135deg, #38bdf8, #6366f1);
  box-shadow: 0 10px 26px rgba(56, 189, 248, 0.25);
}
.submit-btn:hover {
  background: linear-gradient(135deg, #4cc9fb, #7c7ff5);
}
.join-mode-switch {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 8px;
  margin-bottom: 14px;
}
.join-mode-btn {
  padding: 9px 0;
  border-radius: 10px;
  border: 1px solid rgba(56, 189, 248, 0.2);
  background: rgba(7, 13, 24, 0.4);
  color: #8498b1;
  font-size: 12.5px;
  font-weight: 600;
  cursor: pointer;
  transition: 0.18s;
}
.join-mode-btn.active {
  border-color: rgba(56, 189, 248, 0.45);
  background: rgba(56, 189, 248, 0.1);
  color: #eaf3ff;
}
.invite-row {
  display: flex;
  gap: 8px;
  width: 100%;
}
.invite-row .el-input {
  flex: 1;
}
.invite-error {
  margin-top: 6px;
  font-size: 11.5px;
  color: #fca5a5;
}
.invite-preview {
  margin-top: 8px;
  padding: 8px 10px;
  border-radius: 9px;
  border: 1px solid rgba(56, 189, 248, 0.2);
  background: rgba(16, 27, 43, 0.8);
  width: 100%;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.invite-preview-name {
  font-size: 12.5px;
  font-weight: 600;
  color: #eaf3ff;
}
.invite-preview-role {
  font-size: 11.5px;
  color: #93c5fd;
  white-space: nowrap;
}
.form-switch {
  margin-top: 20px;
  text-align: center;
  font-size: 12.5px;
  color: #8498b1;
}
.form-switch a {
  color: #38bdf8;
  text-decoration: none;
  font-weight: 600;
}
.form-switch a:hover {
  text-decoration: underline;
}
.form-copyright {
  margin-top: auto;
  padding-top: 26px;
  font-size: 11px;
  color: #566a85;
}
@media (max-width: 860px) {
  .login-shell {
    grid-template-columns: 1fr;
    min-height: 0;
  }
  .brand-panel {
    display: none;
  }
  .form-panel {
    padding: 34px 26px 22px;
  }
}
</style>
