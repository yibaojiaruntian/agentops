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
          <div class="brand-eyebrow">告警到结论</div>
          <h1>把一次故障的排查<br />留成可复查的记录</h1>
          <p>告警进来以后，事故、服务拓扑、工具取证和诊断结论串在同一条时间线上，复核时不用再翻聊天记录。</p>
        </div>

        <ul class="brand-points">
          <li>
            <span class="point-dot"></span>
            <div>
              <strong>告警接入</strong>
              <small>Alertmanager 推送后按服务与指纹合并成事故</small>
            </div>
          </li>
          <li>
            <span class="point-dot"></span>
            <div>
              <strong>工具取证</strong>
              <small>指标、日志、调用链、容器状态按时间窗取数</small>
            </div>
          </li>
          <li>
            <span class="point-dot"></span>
            <div>
              <strong>组织与角色</strong>
              <small>admin / editor / viewer 分工，数据按组织隔离</small>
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
  min-height: 100vh;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 28px 20px;
  background: var(--bg);
}
.login-shell {
  width: min(1040px, 100%);
  min-height: 600px;
  display: grid;
  grid-template-columns: 1.05fr 1fr;
  border: 1px solid var(--line);
  border-radius: var(--radius-lg);
  overflow: hidden;
  background: var(--panel);
  box-shadow: var(--shadow);
}
.brand-panel {
  display: flex;
  flex-direction: column;
  padding: 32px 36px 26px;
  background: var(--bg-soft);
  border-right: 1px solid var(--line);
}
.brand-top { display: flex; align-items: center; gap: 10px; }
.brand-mark {
  width: 28px;
  height: 28px;
  border-radius: 8px;
  display: flex;
  align-items: center;
  justify-content: center;
  font-weight: 800;
  font-size: 14px;
  background: var(--accent);
  color: var(--on-accent);
}
.brand-title { font-size: 14px; font-weight: 800; letter-spacing: 0.2px; }
.brand-sub { font-size: 10.5px; color: var(--text-3); }
.brand-copy { margin: auto 0; max-width: 380px; }
.brand-eyebrow {
  display: inline-block;
  font-size: 11px;
  font-weight: 600;
  letter-spacing: 0.1em;
  color: var(--accent-ink);
}
.brand-copy h1 {
  margin: 8px 0 10px;
  font-size: 26px;
  line-height: 1.4;
  font-weight: 800;
  letter-spacing: 0.2px;
  color: var(--text);
}
.brand-copy p {
  margin: 0;
  font-size: 12.5px;
  line-height: 1.85;
  color: var(--text-3);
}
.brand-points {
  list-style: none;
  margin: 26px 0 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 11px;
}
.brand-points li { display: flex; gap: 9px; align-items: flex-start; }
.point-dot {
  flex: none;
  width: 5px;
  height: 5px;
  margin-top: 7px;
  border-radius: 50%;
  background: var(--accent);
}
.brand-points strong { display: block; font-size: 12px; font-weight: 600; color: var(--text-2); }
.brand-points small { display: block; margin-top: 2px; font-size: 11.5px; line-height: 1.65; color: var(--text-3); }
.brand-foot {
  display: flex;
  align-items: center;
  gap: 7px;
  font-size: 10.5px;
  color: var(--text-3);
}
.pulse { width: 6px; height: 6px; border-radius: 50%; background: var(--ok); }
.form-panel {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  padding: 32px 36px;
}
.form-card { width: 100%; max-width: 320px; }
.mode-tabs {
  position: relative;
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 2px;
  padding: 3px;
  border-radius: var(--radius);
  border: 1px solid var(--line);
  background: var(--tint);
  margin-bottom: 18px;
}
.mode-tab {
  position: relative;
  z-index: 1;
  padding: 6px 0;
  text-align: center;
  font-size: 12px;
  color: var(--text-3);
  border-radius: var(--radius-sm);
  cursor: pointer;
  background: transparent;
  border: 0;
  font-family: inherit;
  transition: color 0.18s;
}
.mode-tab.active { color: var(--text); font-weight: 600; }
.mode-slider {
  position: absolute;
  top: 3px;
  left: 3px;
  width: calc(50% - 4px);
  height: calc(100% - 6px);
  border-radius: var(--radius-sm);
  background: var(--panel);
  box-shadow: var(--shadow);
  transition: transform 0.22s cubic-bezier(0.16, 1, 0.3, 1);
}
.mode-slider.register { transform: translateX(calc(100% + 2px)); }
.form-title { margin: 0 0 4px; font-size: 18px; font-weight: 800; color: var(--text); }
.form-subtitle { margin: 0 0 16px; font-size: 11.5px; color: var(--text-3); }
.form-error { margin-bottom: 12px; }
.auth-form { display: flex; flex-direction: column; }
.submit-btn { width: 100%; margin-top: 4px; }
.join-mode-switch {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 2px;
  padding: 3px;
  border-radius: var(--radius-sm);
  border: 1px solid var(--line);
  background: var(--tint);
  margin-bottom: 14px;
}
.join-mode-btn {
  padding: 5px 0;
  border-radius: 6px;
  border: 0;
  background: transparent;
  font-size: 11.5px;
  color: var(--text-3);
  cursor: pointer;
  font-family: inherit;
  transition: color 0.18s, background 0.18s;
}
.join-mode-btn:hover { color: var(--text-2); }
.join-mode-btn.active { background: var(--panel); color: var(--text); font-weight: 600; box-shadow: var(--shadow); }
.invite-row { display: flex; gap: 8px; width: 100%; }
.invite-error { margin-top: 4px; font-size: 11.5px; color: var(--err-ink); }
.invite-preview {
  margin-top: 6px;
  padding: 8px 10px;
  border-radius: var(--radius-sm);
  border: 1px solid var(--ok-line);
  background: var(--ok-soft);
}
.invite-preview-name { font-size: 12px; font-weight: 600; color: var(--text); }
.invite-preview-role { margin-top: 2px; font-size: 11px; color: var(--text-2); }
.form-switch { margin-top: 14px; text-align: center; font-size: 11.5px; color: var(--text-3); }
.form-switch a { color: var(--accent-ink); cursor: pointer; }
.form-copyright { margin-top: 18px; font-size: 10.5px; color: var(--text-3); text-align: center; }
@media (max-width: 900px) {
  .login-shell { grid-template-columns: 1fr; }
  .brand-panel { border-right: 0; border-bottom: 1px solid var(--line); }
  .brand-copy { margin: 20px 0; }
}
</style>
