<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import {
  ArrowLeft, ArrowRight, CircleCheck, Clock, DataAnalysis, Delete,
  RefreshRight, WarningFilled,
} from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { api, type AssessmentResult, type AssessmentResultSummary, type AssessmentScale } from './api'

type View = 'catalog' | 'answering' | 'result' | 'history'

const view = ref<View>('catalog')
const loading = ref(true)
const submitting = ref(false)
const retrying = ref(false)
const deletingId = ref<string | null>(null)
const openingId = ref<string | null>(null)
const pollingResultId = ref<string | null>(null)
const errorMessage = ref('')
const scales = ref<AssessmentScale[]>([])
const history = ref<AssessmentResultSummary[]>([])
const selectedScale = ref<AssessmentScale | null>(null)
const selectedResult = ref<AssessmentResult | null>(null)
const answers = ref<Record<string, number>>({})
const currentIndex = ref(0)
const submissionKey = ref('')
let pollTimer: number | undefined
let pollAttempts = 0
const MAX_POLL_ATTEMPTS = 25

const currentQuestion = computed(() => selectedScale.value?.questions[currentIndex.value] ?? null)
const answeredCount = computed(() => Object.keys(answers.value).length)
const currentAnswer = computed<number | undefined>({
  get: () => currentQuestion.value ? answers.value[currentQuestion.value.code] : undefined,
  set: (value) => {
    if (currentQuestion.value && value !== undefined) answers.value[currentQuestion.value.code] = value
  },
})

function messageOf(error: unknown): string {
  return error instanceof Error ? error.message : '暂时无法完成操作，请稍后再试。'
}

function summaryOf(result: AssessmentResult): AssessmentResultSummary {
  const {
    id, scaleCode, scaleVersion, scoringVersion, rawScore, standardizedScore,
    severityCode, severityLabel, riskLevel, interpretationStatus, completedAt,
  } = result
  return {
    id, scaleCode, scaleVersion, scoringVersion, rawScore, standardizedScore,
    severityCode, severityLabel, riskLevel, interpretationStatus, completedAt,
  }
}

function applyResult(result: AssessmentResult) {
  if (selectedResult.value?.id === result.id) selectedResult.value = result
  history.value = history.value.map((item) => item.id === result.id ? summaryOf(result) : item)
}

function stopInterpretationPolling() {
  if (pollTimer !== undefined) window.clearTimeout(pollTimer)
  pollTimer = undefined
  pollAttempts = 0
  pollingResultId.value = null
}

function scheduleInterpretationPoll(resultId: string) {
  pollTimer = window.setTimeout(() => pollInterpretation(resultId), 800)
}

async function pollInterpretation(resultId: string) {
  if (selectedResult.value?.id !== resultId || pollingResultId.value !== resultId) {
    stopInterpretationPolling()
    return
  }
  pollAttempts += 1
  try {
    const result = await api.assessmentResult(resultId)
    applyResult(result)
    if (result.interpretationStatus !== 'PENDING' && result.interpretationStatus !== 'INTERPRETING') {
      stopInterpretationPolling()
      return
    }
  } catch {
    // The score is already visible; a transient polling error must not replace it with an error page.
  }
  if (pollAttempts >= MAX_POLL_ATTEMPTS) {
    stopInterpretationPolling()
  } else {
    scheduleInterpretationPoll(resultId)
  }
}

function startInterpretationPolling(result: AssessmentResult) {
  stopInterpretationPolling()
  if (result.interpretationStatus !== 'PENDING' && result.interpretationStatus !== 'INTERPRETING') return
  pollingResultId.value = result.id
  scheduleInterpretationPoll(result.id)
}

async function loadWorkspace() {
  loading.value = true
  errorMessage.value = ''
  try {
    const [scaleData, resultData] = await Promise.all([api.assessmentScales(), api.assessmentResults()])
    scales.value = scaleData
    history.value = resultData
  } catch (error) {
    errorMessage.value = messageOf(error)
  } finally {
    loading.value = false
  }
}

function start(scale: AssessmentScale) {
  selectedScale.value = scale
  selectedResult.value = null
  answers.value = {}
  currentIndex.value = 0
  submissionKey.value = crypto.randomUUID()
  errorMessage.value = ''
  view.value = 'answering'
  window.scrollTo({ top: 0, behavior: 'smooth' })
}

async function leaveAssessment() {
  if (answeredCount.value) {
    try {
      await ElMessageBox.confirm('当前作答尚未提交，离开后不会保存。', '返回量表列表', {
        confirmButtonText: '确认离开',
        cancelButtonText: '继续作答',
        type: 'warning',
      })
    } catch {
      return
    }
  }
  view.value = 'catalog'
}

function previousQuestion() {
  if (currentIndex.value > 0) currentIndex.value -= 1
}

async function nextQuestion() {
  if (currentAnswer.value === undefined || !selectedScale.value) return
  if (currentIndex.value < selectedScale.value.questions.length - 1) {
    currentIndex.value += 1
    return
  }
  await submit()
}

async function submit() {
  if (!selectedScale.value || submitting.value) return
  submitting.value = true
  errorMessage.value = ''
  try {
    const result = await api.submitAssessment({
      scaleCode: selectedScale.value.code,
      scaleVersion: selectedScale.value.version,
      answers: answers.value,
    }, submissionKey.value)
    selectedResult.value = result
    history.value = [summaryOf(result), ...history.value.filter((item) => item.id !== result.id)]
    view.value = 'result'
    window.scrollTo({ top: 0, behavior: 'smooth' })
    startInterpretationPolling(result)
  } catch (error) {
    errorMessage.value = messageOf(error)
  } finally {
    submitting.value = false
  }
}

async function showResult(result: AssessmentResultSummary) {
  if (openingId.value) return
  openingId.value = result.id
  errorMessage.value = ''
  try {
    const detail = await api.assessmentResult(result.id)
    selectedResult.value = detail
    selectedScale.value = scales.value.find((scale) => scale.code === detail.scaleCode) ?? null
    view.value = 'result'
    window.scrollTo({ top: 0, behavior: 'smooth' })
    startInterpretationPolling(detail)
  } catch (error) {
    errorMessage.value = messageOf(error)
  } finally {
    openingId.value = null
  }
}

async function retryInterpretation() {
  if (!selectedResult.value || retrying.value) return
  stopInterpretationPolling()
  retrying.value = true
  errorMessage.value = ''
  try {
    const result = await api.retryAssessmentInterpretation(selectedResult.value.id)
    selectedResult.value = result
    applyResult(result)
    startInterpretationPolling(result)
    ElMessage.success(result.interpretationStatus === 'READY' ? '解读已更新' : '已返回规则说明')
  } catch (error) {
    errorMessage.value = messageOf(error)
  } finally {
    retrying.value = false
  }
}

async function deleteResult(result: Pick<AssessmentResultSummary, 'id'>) {
  try {
    await ElMessageBox.confirm('删除后，答案和解读内容将无法恢复。', '删除测评记录', {
      confirmButtonText: '删除',
      cancelButtonText: '取消',
      type: 'warning',
    })
  } catch {
    return
  }
  deletingId.value = result.id
  try {
    await api.deleteAssessmentResult(result.id)
    history.value = history.value.filter((item) => item.id !== result.id)
    if (selectedResult.value?.id === result.id) {
      stopInterpretationPolling()
      selectedResult.value = null
      view.value = 'history'
    }
    ElMessage.success('测评记录已删除')
  } catch (error) {
    errorMessage.value = messageOf(error)
  } finally {
    deletingId.value = null
  }
}

function scaleName(code: string): string {
  return scales.value.find((scale) => scale.code === code)?.name ?? code
}

function scoreText(result: AssessmentResult | AssessmentResultSummary): string {
  return result.standardizedScore === null
    ? `${result.rawScore} 分`
    : `${result.standardizedScore} 分`
}

function scoreNote(result: AssessmentResult | AssessmentResultSummary): string {
  return result.standardizedScore === null
    ? `原始分 ${result.rawScore}`
    : `标准分 ${result.standardizedScore}，原始分 ${result.rawScore}`
}

function dateText(value: string): string {
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return value
  return new Intl.DateTimeFormat('zh-CN', {
    year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit',
  }).format(date)
}

onMounted(loadWorkspace)
onBeforeUnmount(stopInterpretationPolling)
</script>

<template>
  <section class="page assessment-page">
    <div class="assessment-heading">
      <div>
        <p class="eyebrow">了解近期状态</p>
        <h1>心理测评</h1>
        <p class="intro">量表结果用于自我了解，不构成医学诊断。你的答案和解读会加密保存。</p>
      </div>
      <div v-if="view !== 'answering'" class="view-switch" aria-label="测评视图">
        <button :class="{ active: view === 'catalog' }" @click="view = 'catalog'">可用量表</button>
        <button :class="{ active: view === 'history' }" @click="view = 'history'">历史记录</button>
      </div>
    </div>

    <div v-if="errorMessage" class="assessment-error" role="alert">
      <WarningFilled aria-hidden="true" />
      <span>{{ errorMessage }}</span>
      <button v-if="view === 'catalog' || view === 'history'" @click="loadWorkspace">重试</button>
    </div>

    <div v-if="loading" class="assessment-loading" aria-live="polite">
      <el-icon class="is-loading"><RefreshRight /></el-icon>
      正在加载测评
    </div>

    <template v-else-if="view === 'catalog'">
      <div v-if="!scales.length" class="assessment-empty">
        <DataAnalysis aria-hidden="true" />
        <h2>暂无可用量表</h2>
        <p>请稍后再来查看。</p>
      </div>
      <div v-else class="scale-grid">
        <article v-for="scale in scales" :key="scale.code" class="scale-card">
          <div class="scale-card-top">
            <span class="scale-code">{{ scale.name }}</span>
            <span class="scale-time"><Clock />{{ scale.estimatedMinutes }} 分钟</span>
          </div>
          <h2>{{ scale.description }}</h2>
          <p>{{ scale.recallPeriod }} · {{ scale.questions.length }} 道题</p>
          <button class="scale-start" @click="start(scale)">
            开始测评 <ArrowRight aria-hidden="true" />
          </button>
        </article>
      </div>
      <p class="privacy-note">评分由平台规则在本地完成。AI 仅接收量表名称、分数、程度与风险级别，不接收身份信息和原始答案。</p>
    </template>

    <template v-else-if="view === 'answering' && selectedScale && currentQuestion">
      <div class="answer-toolbar">
        <button class="back-button" @click="leaveAssessment"><ArrowLeft />返回</button>
        <span>已回答 {{ answeredCount }} / {{ selectedScale.questions.length }}</span>
      </div>
      <form class="question-panel" @submit.prevent="nextQuestion">
        <fieldset>
          <legend>
            <span>第 {{ currentIndex + 1 }} / {{ selectedScale.questions.length }} 题</span>
            {{ currentQuestion.text }}
          </legend>
          <p>{{ selectedScale.recallPeriod }}，这项情况出现的频率是：</p>
          <el-radio-group v-model="currentAnswer" class="answer-options" :aria-label="currentQuestion.text">
            <el-radio v-for="option in selectedScale.options" :key="option.value" :value="option.value" border>
              {{ option.label }}
            </el-radio>
          </el-radio-group>
        </fieldset>
        <div class="question-actions">
          <button type="button" class="secondary-button" :disabled="currentIndex === 0" @click="previousQuestion">
            <ArrowLeft />上一题
          </button>
          <button type="submit" class="primary-button" :disabled="currentAnswer === undefined || submitting">
            <el-icon v-if="submitting" class="is-loading"><RefreshRight /></el-icon>
            <template v-else-if="currentIndex === selectedScale.questions.length - 1"><CircleCheck />提交测评</template>
            <template v-else>下一题<ArrowRight /></template>
          </button>
        </div>
      </form>
    </template>

    <template v-else-if="view === 'result' && selectedResult">
      <div class="result-toolbar">
        <button class="back-button" @click="view = 'catalog'"><ArrowLeft />返回量表</button>
        <span>{{ dateText(selectedResult.completedAt) }}</span>
      </div>

      <section v-if="selectedResult.riskLevel === 'HIGH'" class="safety-panel" role="alert">
        <WarningFilled aria-hidden="true" />
        <div>
          <h2>请先照顾好此刻的安全</h2>
          <p>{{ selectedResult.riskMessage }}</p>
          <p><strong>如有立即危险，请拨打 120 或 110，并尽快让可信任的人陪在你身边。</strong></p>
        </div>
      </section>

      <section class="result-summary" :class="{ 'high-risk': selectedResult.riskLevel === 'HIGH' }">
        <div>
          <p class="result-label">{{ scaleName(selectedResult.scaleCode) }} 测评结果</p>
          <strong>{{ scoreText(selectedResult) }}</strong>
          <small>{{ scoreNote(selectedResult) }}</small>
        </div>
        <div class="severity-block">
          <span>规则分级</span>
          <strong>{{ selectedResult.severityLabel }}</strong>
          <small v-if="selectedResult.riskLevel === 'NONE'">未触发量表内的高风险题目规则</small>
          <small v-else>已触发高风险题目规则</small>
        </div>
      </section>

      <section v-if="selectedResult.interpretation" class="interpretation-panel">
        <div class="interpretation-heading">
          <div>
            <p class="eyebrow">{{ selectedResult.interpretationStatus === 'READY' ? 'AI 自动解读' : '规则说明' }}</p>
            <h2>如何理解这次结果</h2>
          </div>
          <button v-if="selectedResult.interpretationStatus !== 'READY'" class="secondary-button" :disabled="retrying" @click="retryInterpretation">
            <el-icon :class="{ 'is-loading': retrying }"><RefreshRight /></el-icon>{{ retrying ? '获取中' : '重新获取解读' }}
          </button>
        </div>
        <p class="interpretation-summary">{{ selectedResult.interpretation.summary }}</p>
        <div class="guidance-columns">
          <div>
            <h3>可以从这里开始</h3>
            <ul><li v-for="item in selectedResult.interpretation.suggestions" :key="item">{{ item }}</li></ul>
          </div>
          <div>
            <h3>建议寻求专业支持的情况</h3>
            <ul><li v-for="item in selectedResult.interpretation.seekProfessionalHelpWhen" :key="item">{{ item }}</li></ul>
          </div>
        </div>
        <p class="disclaimer">{{ selectedResult.interpretation.disclaimer }}</p>
      </section>
      <section v-else-if="selectedResult.interpretationStatus === 'PENDING' || selectedResult.interpretationStatus === 'INTERPRETING'" class="interpretation-state" aria-live="polite">
        <el-icon class="is-loading"><RefreshRight /></el-icon>
        <div>
          <h2>正在生成解读</h2>
          <p>评分结果已经保存，可以稍后从历史记录返回查看。</p>
          <button v-if="pollingResultId !== selectedResult.id" class="secondary-button" :disabled="retrying" @click="retryInterpretation">重新获取解读</button>
        </div>
      </section>
      <section v-else class="interpretation-state">
        <WarningFilled aria-hidden="true" />
        <div><h2>暂时无法获取解读</h2><button class="secondary-button" :disabled="retrying" @click="retryInterpretation">重新获取解读</button></div>
      </section>
    </template>

    <template v-else-if="view === 'history'">
      <div v-if="!history.length" class="assessment-empty">
        <DataAnalysis aria-hidden="true" />
        <h2>还没有测评记录</h2>
        <button class="primary-button" @click="view = 'catalog'">选择一个量表</button>
      </div>
      <div v-else class="history-list">
        <article v-for="item in history" :key="item.id" class="history-item">
          <button class="history-main" :disabled="openingId === item.id" @click="showResult(item)">
            <span class="history-name">{{ scaleName(item.scaleCode) }}</span>
            <strong>{{ item.severityLabel }}</strong>
            <small>{{ scoreText(item) }} · {{ dateText(item.completedAt) }}</small>
            <el-icon v-if="openingId === item.id" class="is-loading"><RefreshRight /></el-icon>
            <ArrowRight v-else aria-hidden="true" />
          </button>
          <el-tooltip content="删除记录" placement="top">
            <button class="delete-button" :disabled="deletingId === item.id" aria-label="删除测评记录" @click="deleteResult(item)">
              <el-icon :class="{ 'is-loading': deletingId === item.id }"><RefreshRight v-if="deletingId === item.id" /><Delete v-else /></el-icon>
            </button>
          </el-tooltip>
        </article>
      </div>
    </template>
  </section>
</template>

<style scoped>
.assessment-page { max-width: 980px; }
.assessment-heading { display: flex; align-items: flex-end; justify-content: space-between; gap: 28px; }
.assessment-heading h1 { font-size: 38px; }
.view-switch { display: inline-grid; grid-template-columns: 1fr 1fr; border: 1px solid #c8ddd4; border-radius: 8px; padding: 3px; background: #edf5f1; }
.view-switch button { min-height: 34px; border: 0; border-radius: 6px; padding: 0 14px; background: transparent; color: #557169; font-weight: 700; }
.view-switch button.active { background: #fff; color: #1e6956; box-shadow: 0 1px 4px rgb(30 77 64 / .12); }
.assessment-error { display: flex; align-items: center; gap: 10px; margin-top: 24px; border: 1px solid #e6b6aa; border-radius: 8px; background: #fff7f5; padding: 12px 14px; color: #914c3d; }
.assessment-error > svg { width: 18px; flex: 0 0 auto; }
.assessment-error span { flex: 1; }
.assessment-error button { border: 0; background: transparent; color: inherit; font-weight: 700; }
.assessment-loading, .assessment-empty { display: grid; min-height: 320px; place-content: center; justify-items: center; gap: 10px; color: #6f857d; text-align: center; }
.assessment-loading { display: flex; align-items: center; justify-content: center; }
.assessment-empty > svg { width: 38px; color: #6fa38f; }
.assessment-empty h2, .assessment-empty p { margin: 0; }
.assessment-empty h2 { color: #31594e; font-size: 20px; }
.scale-grid { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 14px; margin-top: 38px; }
.scale-card { display: flex; min-height: 250px; flex-direction: column; border: 1px solid #d6e6df; border-radius: 8px; background: #fff; padding: 22px; }
.scale-card-top { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.scale-code { border-radius: 5px; background: #e8f3ee; padding: 5px 8px; color: #1f705c; font-size: 12px; font-weight: 800; }
.scale-time { display: inline-flex; align-items: center; gap: 4px; color: #7a8e87; font-size: 12px; }
.scale-time svg { width: 14px; }
.scale-card h2 { margin: 25px 0 10px; color: #294e44; font-size: 18px; line-height: 1.5; }
.scale-card p { margin: 0; color: #71867f; font-size: 13px; }
.scale-start { display: flex; min-height: 38px; align-items: center; justify-content: space-between; margin-top: auto; border: 0; border-top: 1px solid #e8f0ed; background: transparent; padding: 15px 0 0; color: #216f5b; font-weight: 800; }
.scale-start svg { width: 17px; }
.privacy-note { max-width: 760px; margin: 24px auto 0; color: #758981; font-size: 12px; line-height: 1.7; text-align: center; }
.answer-toolbar, .result-toolbar { display: flex; align-items: center; justify-content: space-between; gap: 20px; margin-top: 34px; color: #71867f; font-size: 13px; }
.back-button { display: inline-flex; min-height: 36px; align-items: center; gap: 6px; border: 0; background: transparent; padding: 0; color: #286f5c; font-weight: 700; }
.back-button svg { width: 17px; }
.question-panel { margin-top: 18px; border: 1px solid #d5e5de; border-radius: 8px; background: #fff; padding: 34px; }
.question-panel fieldset { min-width: 0; margin: 0; border: 0; padding: 0; }
.question-panel legend { display: grid; max-width: 720px; gap: 14px; color: #254a40; font-size: 24px; font-weight: 800; line-height: 1.45; }
.question-panel legend span { color: #4b8b76; font-size: 12px; }
.question-panel fieldset > p { margin: 18px 0 22px; color: #71867f; }
.answer-options { display: grid; gap: 10px; }
.answer-options :deep(.el-radio) { width: 100%; height: auto; min-height: 48px; margin: 0; border-color: #d3e2dc; border-radius: 8px; padding: 11px 14px; }
.answer-options :deep(.el-radio.is-bordered.is-checked) { border-color: #247961; background: #edf7f2; }
.answer-options :deep(.el-radio__label) { color: #365c51; white-space: normal; }
.question-actions { display: flex; justify-content: space-between; gap: 14px; margin-top: 30px; border-top: 1px solid #e6efeb; padding-top: 22px; }
.secondary-button { display: inline-flex; min-height: 40px; align-items: center; justify-content: center; gap: 7px; border: 1px solid #c7dcd3; border-radius: 8px; background: #fff; padding: 0 14px; color: #2b705e; font-weight: 700; }
.secondary-button:disabled { cursor: not-allowed; opacity: .45; }
.secondary-button svg, .primary-button svg { width: 17px; }
.safety-panel { display: grid; grid-template-columns: 24px 1fr; gap: 14px; margin-top: 22px; border: 1px solid #df9b8c; border-radius: 8px; background: #fff5f2; padding: 22px; color: #743f35; }
.safety-panel > svg { width: 22px; color: #c45742; }
.safety-panel h2 { margin: 0 0 8px; font-size: 19px; }
.safety-panel p { margin: 6px 0; line-height: 1.65; }
.result-summary { display: grid; grid-template-columns: 1fr 1fr; margin-top: 22px; border: 1px solid #c9ded5; border-radius: 8px; background: #edf6f2; }
.result-summary > div { display: grid; align-content: center; min-height: 170px; padding: 28px; }
.result-summary > div + div { border-left: 1px solid #c9ded5; }
.result-summary p, .result-summary span, .result-summary small { margin: 0; color: #637b72; }
.result-summary > div > strong { margin: 8px 0 4px; color: #205f4e; font-size: 34px; }
.result-summary.high-risk { border-color: #e4b5aa; background: #fff9f7; }
.result-label { font-size: 13px; font-weight: 700; }
.severity-block > strong { font-size: 26px !important; }
.interpretation-panel { margin-top: 34px; border-top: 1px solid #dce8e3; border-bottom: 1px solid #dce8e3; padding: 30px 0; }
.interpretation-heading { display: flex; align-items: flex-start; justify-content: space-between; gap: 18px; }
.interpretation-heading h2 { margin: 0; font-size: 23px; }
.interpretation-summary { max-width: 760px; margin: 22px 0; color: #45655c; font-size: 16px; line-height: 1.75; }
.guidance-columns { display: grid; grid-template-columns: 1fr 1fr; gap: 34px; }
.guidance-columns h3 { margin: 0 0 12px; color: #31594e; font-size: 15px; }
.guidance-columns ul { margin: 0; padding-left: 19px; color: #587168; line-height: 1.75; }
.guidance-columns li + li { margin-top: 6px; }
.disclaimer { margin: 25px 0 0; border-left: 3px solid #8aaca0; padding-left: 12px; color: #758981; font-size: 12px; line-height: 1.7; }
.interpretation-state { display: flex; align-items: center; gap: 14px; margin-top: 30px; border-top: 1px solid #dce8e3; border-bottom: 1px solid #dce8e3; padding: 26px 0; color: #527168; }
.interpretation-state > svg, .interpretation-state > .el-icon { width: 22px; flex: 0 0 auto; font-size: 22px; }
.interpretation-state h2, .interpretation-state p { margin: 0; }
.interpretation-state h2 { color: #31594e; font-size: 18px; }
.interpretation-state p { margin-top: 5px; color: #71867f; }
.history-list { display: grid; gap: 10px; margin-top: 34px; }
.history-item { display: grid; grid-template-columns: 1fr 48px; align-items: stretch; overflow: hidden; border: 1px solid #d7e5df; border-radius: 8px; background: #fff; }
.history-main { display: grid; min-width: 0; grid-template-columns: minmax(100px, .8fr) minmax(80px, .5fr) 1.4fr 20px; align-items: center; gap: 16px; border: 0; background: transparent; padding: 18px 20px; text-align: left; }
.history-main:hover { background: #f6faf8; }
.history-name { color: #286f5c; font-weight: 800; }
.history-main strong { color: #345b50; }
.history-main small { overflow: hidden; color: #7b8f88; text-overflow: ellipsis; white-space: nowrap; }
.history-main svg { width: 17px; color: #719087; }
.delete-button { display: grid; width: 48px; border: 0; border-left: 1px solid #e3ece8; background: transparent; color: #9b5a4d; place-items: center; }
.delete-button:hover { background: #fff5f2; }
.delete-button .el-icon { font-size: 17px; }
button:focus-visible, :deep(.el-radio:focus-visible) { outline: 3px solid rgb(36 121 97 / .22); outline-offset: 2px; }
@media (max-width: 780px) {
  .assessment-heading { align-items: flex-start; flex-direction: column; }
  .view-switch { width: 100%; }
  .scale-grid { grid-template-columns: 1fr; }
  .scale-card { min-height: 210px; }
  .result-summary, .guidance-columns { grid-template-columns: 1fr; }
  .result-summary > div + div { border-top: 1px solid #c9ded5; border-left: 0; }
  .history-main { grid-template-columns: 1fr 1fr 20px; }
  .history-main small { grid-column: 1 / 3; grid-row: 2; }
  .history-main > svg { grid-column: 3; grid-row: 1 / 3; }
}
@media (max-width: 520px) {
  .assessment-heading h1 { font-size: 32px; }
  .question-panel { padding: 24px 18px; }
  .question-panel legend { font-size: 20px; }
  .question-actions { align-items: stretch; flex-direction: column-reverse; }
  .question-actions button { width: 100%; }
  .interpretation-heading { flex-direction: column; }
  .interpretation-heading .secondary-button { width: 100%; }
  .result-summary > div { min-height: 135px; padding: 22px; }
  .history-main { gap: 8px; padding: 15px; }
}
@media (prefers-reduced-motion: reduce) {
  *, *::before, *::after { scroll-behavior: auto !important; transition-duration: .01ms !important; }
}
</style>
