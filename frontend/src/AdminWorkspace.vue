<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { Check, Close, Loading, Refresh, Warning } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { api, type User } from './api'

type WorkspaceTab = 'dashboard' | 'queue' | 'users' | 'applications' | 'reports' | 'crisis' | 'audit'
type RecordValue = Record<string, unknown>

const props = defineProps<{ user: User }>()
const activeTab = ref<WorkspaceTab>('dashboard')
const loading = ref(false)
const errorMessage = ref('')
const data = ref<RecordValue[]>([])
const dashboard = ref<RecordValue | null>(null)
const selected = ref<RecordValue | null>(null)
const actionReason = ref('')
const actionValue = ref('')

const isAdmin = computed(() => props.user.roles.some((role) => role === 'ADMIN' || role === 'SUPER_ADMIN'))
const isVolunteer = computed(() => props.user.roles.includes('VOLUNTEER'))
const tabs = computed(() => {
  const items: { key: WorkspaceTab; label: string }[] = [
    { key: 'dashboard', label: '概览' },
    { key: 'queue', label: '审核队列' },
    { key: 'crisis', label: '危机事件' },
  ]
  if (isAdmin.value) items.push(
    { key: 'users', label: '用户' },
    { key: 'applications', label: '认证申请' },
    { key: 'reports', label: '举报' },
    { key: 'audit', label: '审计' },
  )
  return items
})

function value(item: RecordValue | null, key: string): string {
  const raw = item?.[key]
  return raw === undefined || raw === null || raw === '' ? '-' : String(raw)
}

function setError(error: unknown) {
  errorMessage.value = error instanceof Error ? error.message : '暂时无法加载工作台数据。'
}

async function load(tab: WorkspaceTab = activeTab.value) {
  loading.value = true
  errorMessage.value = ''
  selected.value = null
  try {
    if (tab === 'dashboard') dashboard.value = await api.adminDashboard() as RecordValue
    else if (tab === 'queue') data.value = await api.moderationQueue() as RecordValue[]
    else if (tab === 'users') data.value = await api.adminUsers() as RecordValue[]
    else if (tab === 'applications') {
      const [volunteer, counselor] = await Promise.all([api.adminVolunteerApplications(), api.adminCounselorApplications()])
      data.value = [...(volunteer as RecordValue[]).map((item) => ({ ...item, applicationType: '志愿者' })), ...(counselor as RecordValue[]).map((item) => ({ ...item, applicationType: '咨询师' }))]
    } else if (tab === 'reports') data.value = await api.adminReports() as RecordValue[]
    else if (tab === 'crisis') data.value = await api.crisisEvents() as RecordValue[]
    else if (tab === 'audit') data.value = await api.adminAuditLogs() as RecordValue[]
  } catch (error) { setError(error) } finally { loading.value = false }
}

async function choose(tab: WorkspaceTab) {
  activeTab.value = tab
  await load(tab)
}

async function applyModeration(action: string) {
  if (!selected.value || !actionReason.value.trim()) return
  try {
    await api.moderationAction(String(selected.value.id || selected.value.caseId), { action, reason: actionReason.value.trim() })
    ElMessage.success('处理已提交')
    actionReason.value = ''
    await load()
  } catch (error) { setError(error) }
}

async function addCrisisNote() {
  if (!selected.value || !actionReason.value.trim()) return
  try {
    await api.crisisNote(String(selected.value.id || selected.value.eventId), { content: actionReason.value.trim(), escalate: actionValue.value === 'ESCALATE' })
    ElMessage.success('危机记录已保存')
    actionReason.value = ''
    await load()
  } catch (error) { setError(error) }
}

async function reviewApplication(action: string) {
  if (!selected.value || !actionReason.value.trim()) return
  const id = String(selected.value.id || selected.value.applicationId)
  try {
    if (value(selected.value, 'applicationType') === '咨询师') await api.reviewCounselorApplication(id, { action, reviewNote: actionReason.value.trim() })
    else await api.reviewVolunteerApplication(id, { action, reviewNote: actionReason.value.trim() })
    ElMessage.success('申请处理已提交')
    actionReason.value = ''
    await load()
  } catch (error) { setError(error) }
}

onMounted(() => load())
</script>

<template>
  <section class="workspace-page page">
    <div class="page-title-row">
      <div>
        <p class="eyebrow">安全运营</p>
        <h1>{{ isAdmin ? '管理工作台' : '社区守护工作台' }}</h1>
        <p class="intro">只展示当前角色有权查看的最小上下文，正文和敏感身份不会在列表中展开。</p>
      </div>
      <button class="soft-button" aria-label="刷新工作台" @click="load()"><el-icon><Refresh /></el-icon>刷新</button>
    </div>

    <div class="workspace-tabs" role="tablist" aria-label="工作台视图">
      <button v-for="tab in tabs" :key="tab.key" role="tab" :aria-selected="activeTab === tab.key" :class="{ selected: activeTab === tab.key }" @click="choose(tab.key)">{{ tab.label }}</button>
    </div>

    <div v-if="errorMessage" class="inline-error" role="alert">{{ errorMessage }}</div>
    <div v-if="loading" class="loading-state"><el-icon class="is-loading"><Loading /></el-icon>正在加载</div>

    <section v-else-if="activeTab === 'dashboard'" class="workspace-grid">
      <div class="metric-card"><span>待处理审核</span><strong>{{ value(dashboard, 'pendingModerationCount') }}</strong></div>
      <div class="metric-card"><span>待处理举报</span><strong>{{ value(dashboard, 'pendingReportCount') }}</strong></div>
      <div class="metric-card"><span>待处理申请</span><strong>{{ value(dashboard, 'pendingApplicationCount') }}</strong></div>
      <div class="metric-card"><span>危机事件</span><strong>{{ value(dashboard, 'openCrisisCount') }}</strong></div>
      <div class="workspace-note"><el-icon><Warning /></el-icon><p>高风险处置需要保留理由和 TraceId；不要把用户正文复制到外部工具。</p></div>
    </section>

    <section v-else class="workspace-grid workspace-list-grid">
      <div class="workspace-list" :aria-label="tabs.find((tab) => tab.key === activeTab)?.label">
        <div v-if="!data.length" class="empty-state">当前没有待处理项目。</div>
        <button v-for="item in data" :key="String(item.id || item.caseId || item.eventId)" class="workspace-row" :class="{ selected: selected === item }" @click="selected = item">
          <div><strong>{{ value(item, 'title') !== '-' ? value(item, 'title') : value(item, 'applicationType') }}</strong><p>{{ value(item, 'status') }} · {{ value(item, 'createdAt') }}</p></div>
          <el-icon><Warning /></el-icon>
        </button>
      </div>

      <aside v-if="selected" class="workspace-detail">
        <div class="section-heading compact"><h2>处理详情</h2><button aria-label="关闭详情" @click="selected = null"><el-icon><Close /></el-icon></button></div>
        <dl><template v-for="key in ['id', 'caseId', 'eventId', 'targetType', 'reasonCode', 'status', 'applicationType', 'createdAt']" :key="key"><dt>{{ key }}</dt><dd>{{ value(selected, key) }}</dd></template></dl>
        <textarea v-model="actionReason" maxlength="1000" placeholder="填写处理理由或记录" aria-label="处理理由" />
        <select v-if="activeTab === 'crisis'" v-model="actionValue" aria-label="危机处理动作"><option value="">记录即可</option><option value="ESCALATE">升级处理</option></select>
        <div class="detail-actions">
          <template v-if="activeTab === 'queue'"><button class="primary-button" @click="applyModeration('APPROVE')"><el-icon><Check /></el-icon>通过</button><button class="danger-button" @click="applyModeration('REJECT')">驳回</button></template>
          <template v-else-if="activeTab === 'applications'"><button class="primary-button" @click="reviewApplication('APPROVE')">通过申请</button><button class="danger-button" @click="reviewApplication('REJECT')">驳回申请</button></template>
          <button v-else-if="activeTab === 'crisis'" class="primary-button" @click="addCrisisNote">保存危机记录</button>
          <button v-else class="soft-button" @click="actionReason = ''">清空</button>
        </div>
      </aside>
    </section>
  </section>
</template>
