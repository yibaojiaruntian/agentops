<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { api, toMessage } from '@/api/client'
import {
  NOTIFICATION_CHANNEL_LABELS,
  NOTIFICATION_STATUS_LABELS,
  type NotificationRecord
} from '@/types/notification'

const router = useRouter()
const items = ref<NotificationRecord[]>([])
const loading = ref(false)
const error = ref('')

const hasMock = computed(() =>
  items.value.some((n) => n.channel === 'mock' || n.status === 'mock')
)

const channelText = (c: string) => NOTIFICATION_CHANNEL_LABELS[c] || c
const statusText = (s: string) => NOTIFICATION_STATUS_LABELS[s] || s
const statusTagType = (s: string) =>
  s === 'sent' ? 'success' : s === 'failed' ? 'danger' : 'info'

async function load() {
  loading.value = true
  error.value = ''
  try {
    const res = await api.notifications.list()
    items.value = res.notifications || []
  } catch (e) {
    error.value = toMessage(e)
  } finally {
    loading.value = false
  }
}

function openIncident(incidentId: number) {
  void router.push('/incidents/' + incidentId)
}

onMounted(load)
</script>

<template>
  <div class="notify-page">
    <div class="page-head">
      <div class="head-text">
        <h2 class="head-title">通知记录</h2>
        <p class="head-desc">
          告警创建新事故时触发的通知尝试记录。未配置飞书通知渠道（自建应用或 Webhook）时不会发起真实推送，记录渠道与状态均为
          mock，并明确标注未真实发送。
        </p>
      </div>
      <el-button :loading="loading" @click="load">刷新</el-button>
    </div>

    <el-alert
      v-if="error"
      class="mb-12"
      type="error"
      show-icon
      :closable="false"
      title="通知记录加载失败"
    >
      <template #default>
        <div class="alert-row">
          <span class="alert-msg">{{ error }}</span>
          <el-button size="small" type="danger" plain @click="load">重试</el-button>
        </div>
      </template>
    </el-alert>

    <el-alert
      v-if="!loading && !error && hasMock"
      class="mb-12"
      type="warning"
      show-icon
      :closable="false"
      title="存在 Mock 通知：未配置飞书通知渠道，这些记录未真实发送"
    />

    <el-skeleton v-if="loading" :rows="6" animated />

    <el-empty v-else-if="!error && items.length === 0" description="暂无通知记录" />

    <div v-else-if="items.length > 0" class="table-wrap">
      <el-table :data="items" size="small" class="notify-table" row-key="id">
        <el-table-column type="expand">
          <template #default="{ row }">
            <div class="notify-content">{{ row.content }}</div>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="120">
          <template #default="{ row }">
            <el-tag size="small" effect="dark" :type="statusTagType(row.status)">
              {{ statusText(row.status) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="渠道" width="90">
          <template #default="{ row }">
            <el-tag size="small" effect="plain" type="info">{{ channelText(row.channel) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="title" label="标题" min-width="170" show-overflow-tooltip />
        <el-table-column label="事故" width="110">
          <template #default="{ row }">
            <el-button link type="primary" size="small" @click="openIncident(row.incidentId)">
              事故 #{{ row.incidentId }}
            </el-button>
          </template>
        </el-table-column>
        <el-table-column prop="receiver" label="接收方" width="130" show-overflow-tooltip />
        <el-table-column label="时间" width="180">
          <template #default="{ row }">
            <span class="mono">{{ row.sentAt || '—' }}</span>
          </template>
        </el-table-column>
      </el-table>
    </div>
  </div>
</template>

<style scoped>
.notify-page {
  min-width: 0;
}
.table-wrap {
  width: 100%;
  overflow-x: auto;
}
.notify-table {
  width: 100%;
}
.notify-content {
  white-space: pre-wrap;
  word-break: break-word;
  font-size: 12px;
  line-height: 1.7;
  padding: 0 8px;
  color: var(--text);
}
</style>
