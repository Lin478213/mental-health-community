<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import {
  Bell, ChatDotRound, Close, Compass, Connection, EditPen, FolderOpened,
  Headset, House, Loading, Message, MoreFilled, Plus, Search, StarFilled, DataAnalysis,
} from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { api, createRealtimeClient, type Counselor, type Conversation, type LoginResponse, type Notification, type Post, type User } from './api'
import AssessmentWorkspace from './AssessmentWorkspace.vue'

type Page = 'home' | 'community' | 'assessments' | 'counselors' | 'messages'
const activePage = ref<Page>('home')
const activeConversationId = ref<string | null>(null)
const mobileMenuOpen = ref(false)
const noticeOpen = ref(false)
const composerOpen = ref(false)
const commentsOpen = ref(false)
const requestOpen = ref(false)
const authOpen = ref(false)
const profileOpen = ref(false)
const authMode = ref<'login' | 'register'>('login')
const loading = ref(false)
const authLoading = ref(false)
const errorMessage = ref('')
const postText = ref('')
const selectedMood = ref('有希望')
const selectedTopic = ref('全部')
const searchText = ref('')
const messageText = ref('')
const commentText = ref('')
const requestRecipientId = ref('')
const requestGreeting = ref('')
const published = ref(false)
const authForm = ref({ email: '', password: '', nickname: '' })
const currentUser = ref<User | null>(null)
const posts = ref<Post[]>([])
const counselors = ref<Counselor[]>([])
const conversations = ref<Conversation[]>([])
const messages = ref<any[]>([])
const comments = ref<any[]>([])
const messageRequests = ref<any[]>([])
const commentPost = ref<Post | null>(null)
const notifications = ref<Notification[]>([])
const unreadCount = ref(0)
const liked = ref(new Set<string>())
const favorited = ref(new Set<string>())
let realtime: ReturnType<typeof createRealtimeClient> | null = null

const tabs: { key: Page; label: string; icon: typeof House }[] = [
  { key: 'home', label: '首页', icon: House },
  { key: 'community', label: '倾诉广场', icon: Compass },
  { key: 'assessments', label: '心理测评', icon: DataAnalysis },
  { key: 'counselors', label: '咨询师', icon: Headset },
  { key: 'messages', label: '消息', icon: ChatDotRound },
]
const moods = ['有希望', '疲惫', '焦虑', '低落']
const topics = ['全部', '焦虑', '疲惫', '低落', '有希望']
const emotionCodeByLabel: Record<string, string> = { '有希望': 'HOPEFUL', '疲惫': 'TIRED', '焦虑': 'ANXIETY', '低落': 'LOW_MOOD' }
const emotionLabelByCode: Record<string, string> = { HOPEFUL: '有希望', TIRED: '疲惫', ANXIETY: '焦虑', LOW_MOOD: '低落', LONELY: '孤独', ANGRY: '生气' }
const filteredPosts = computed(() => posts.value.filter((post) => {
  const matchesTopic = selectedTopic.value === '全部' || (post.emotionTags ?? []).some((tag) => (emotionLabelByCode[tag] || tag) === selectedTopic.value) || (post.topics ?? []).includes(selectedTopic.value)
  const query = searchText.value.trim().toLowerCase()
  return matchesTopic && (!query || `${post.content} ${(post.topics ?? []).join(' ')}`.toLowerCase().includes(query))
}))
const activeConversation = computed(() => conversations.value.find((item) => item.id === activeConversationId.value) ?? null)
const primaryRole = computed(() => {
  const roles = currentUser.value?.roles ?? []
  if (roles.includes('SUPER_ADMIN')) return '超级管理员'
  if (roles.includes('ADMIN')) return '管理员'
  if (roles.includes('COUNSELOR')) return '咨询师'
  if (roles.includes('VOLUNTEER')) return '志愿者'
  return '社区成员'
})
const accountStatus = computed(() => currentUser.value?.status === 'ACTIVE' ? '正常' : (currentUser.value?.status || '未知'))

function displayName(post: Post) { return post.anonymous || !post.authorId ? '匿名倾诉' : `成员 ${post.authorId}` }
function initials(name: string) { return name.slice(0, 1) }
function emotionLabel(code?: string) { return code ? (emotionLabelByCode[code] || code) : '分享' }
function timeLabel(value?: string | null) {
  if (!value) return '刚刚'
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return value
  const minutes = Math.max(0, Math.floor((Date.now() - date.getTime()) / 60000))
  return minutes < 1 ? '刚刚' : minutes < 60 ? `${minutes} 分钟前` : `${Math.floor(minutes / 60)} 小时前`
}
function go(page: Page) { activePage.value = page; mobileMenuOpen.value = false; profileOpen.value = false; if (page === 'messages') loadConversations() }
function setError(error: unknown) { errorMessage.value = error instanceof Error ? error.message : '暂时无法完成这项操作，请稍后再试。' }

async function loadDashboard() {
  loading.value = true
  errorMessage.value = ''
  try {
    const [postData, notificationData, count, counselorData] = await Promise.all([
      api.posts(), api.notifications(), api.unreadNotificationCount(), api.counselors(),
    ])
    posts.value = postData
    notifications.value = notificationData
    unreadCount.value = count
    counselors.value = counselorData
  } catch (error) { setError(error) } finally { loading.value = false }
}
async function loadConversations() {
  try { const [items, requests] = await Promise.all([api.conversations(), api.requests()]); conversations.value = items; messageRequests.value = requests } catch (error) { setError(error) }
}
async function openComments(post: Post) {
  commentPost.value = post; commentsOpen.value = true; commentText.value = ''
  try { comments.value = await api.comments(post.id) } catch (error) { setError(error) }
}
async function submitComment() {
  if (!commentPost.value || !commentText.value.trim()) return
  try { const item = await api.comment(commentPost.value.id, { content: commentText.value.trim(), anonymous: true }); comments.value.push(item); commentPost.value.commentCount += 1; commentText.value = '' } catch (error) { setError(error) }
}
async function submitRequest() {
  const recipientId = Number(requestRecipientId.value)
  if (!Number.isSafeInteger(recipientId) || recipientId <= 0 || !requestGreeting.value.trim()) return
  try { const request = await api.createRequest({ recipientId, greeting: requestGreeting.value.trim() }); messageRequests.value.unshift(request); requestRecipientId.value = ''; requestGreeting.value = ''; requestOpen.value = false; ElMessage.success('私信请求已提交') } catch (error) { setError(error) }
}
async function acceptRequest(request: any) {
  try { const conversation = await api.acceptRequest(request.id); messageRequests.value = messageRequests.value.filter((item) => item.id !== request.id); conversations.value.unshift(conversation); await selectConversation(conversation) } catch (error) { setError(error) }
}
async function rejectRequest(request: any) {
  try { await api.rejectRequest(request.id); messageRequests.value = messageRequests.value.filter((item) => item.id !== request.id) } catch (error) { setError(error) }
}
async function selectConversation(conversation: Conversation) {
  activeConversationId.value = conversation.id
  try { messages.value = await api.messages(conversation.id) } catch (error) { setError(error) }
}
async function submitAuth() {
  if (authLoading.value) return
  const email = authForm.value.email.trim().toLowerCase()
  const password = authForm.value.password
  if (!/^[^@\s]+@[^@\s]+\.[^@\s]+$/.test(email)) {
    setError(new Error('请输入完整有效的邮箱地址，例如 name@example.com。'))
    return
  }
  if (password.length < 8 || password.length > 72) {
    setError(new Error('密码长度需要在 8 到 72 位之间。'))
    return
  }
  authLoading.value = true; errorMessage.value = ''
  try {
    const result: LoginResponse = authMode.value === 'login'
      ? await api.login({ email, password })
      : await (async () => { await api.register({ email, password, nickname: authForm.value.nickname.trim() }); return api.login({ email, password }) })()
    currentUser.value = result.user
    authOpen.value = false
    authForm.value = { email: '', password: '', nickname: '' }
    await loadDashboard()
    connectRealtime()
  } catch (error) { setError(error) } finally { authLoading.value = false }
}
async function logout() {
  try { await api.logout() } catch { /* token may already be expired */ }
  realtime?.dispose(); realtime = null; currentUser.value = null; activePage.value = 'home'; profileOpen.value = false; posts.value = []; notifications.value = []; conversations.value = []; authOpen.value = true
}
function connectRealtime() {
  realtime?.dispose()
  realtime = createRealtimeClient({
    onMessage(event) {
      if (activeConversationId.value === event.conversationId) messages.value.push({ id: event.messageId, senderId: event.senderId, body: event.content, sentAt: event.createdAt })
      loadConversations()
    },
    onError(error) { if (currentUser.value) ElMessage.warning(error instanceof Error ? error.message : '实时消息连接暂时不可用') },
  })
  realtime.connect()
}
async function publish() {
  if (!postText.value.trim()) return
  try {
    const post = await api.createPost({ content: postText.value.trim(), anonymous: true, topics: [], emotionTags: [emotionCodeByLabel[selectedMood.value]], imageFileIds: [] })
    posts.value.unshift(post); composerOpen.value = false; postText.value = ''; published.value = true
    window.setTimeout(() => { published.value = false }, 3200)
  } catch (error) { setError(error) }
}
async function toggleLike(post: Post) {
  try {
    if (liked.value.has(post.id)) { await api.like(post.id, false); liked.value.delete(post.id); post.likeCount = Math.max(0, post.likeCount - 1) }
    else { await api.like(post.id); liked.value.add(post.id); post.likeCount += 1 }
  } catch (error) { setError(error) }
}
async function toggleFavorite(post: Post) {
  try {
    if (favorited.value.has(post.id)) { await api.favorite(post.id, false); favorited.value.delete(post.id) }
    else { await api.favorite(post.id); favorited.value.add(post.id) }
  } catch (error) { setError(error) }
}
async function sendMessage() {
  if (!activeConversationId.value || !messageText.value.trim()) return
  const body = messageText.value.trim()
  messageText.value = ''
  try { realtime?.sendDirectMessage(activeConversationId.value, body) } catch (error) { setError(error) }
}
async function markAllRead() {
  try { await api.markAllNotificationsRead(); notifications.value = notifications.value.map((n) => ({ ...n, readAt: n.readAt ?? new Date().toISOString() })); unreadCount.value = 0 } catch (error) { setError(error) }
}

onMounted(async () => {
  try { currentUser.value = await api.me(); await loadDashboard(); connectRealtime() }
  catch { authOpen.value = true }
})
onBeforeUnmount(() => realtime?.dispose())
</script>

<template>
  <div class="app-shell">
    <aside class="sidebar" :class="{ 'is-open': mobileMenuOpen }">
      <div class="brand" @click="go('home')"><span class="brand-mark"><span /></span><span>心岛</span></div>
      <nav aria-label="主导航">
        <button v-for="tab in tabs" :key="tab.key" class="nav-item" :class="{ active: activePage === tab.key }" @click="go(tab.key)"><el-icon><component :is="tab.icon" /></el-icon><span>{{ tab.label }}</span><span v-if="tab.key === 'messages' && conversations.length" class="unread">{{ conversations.length }}</span></button>
      </nav>
      <div class="sidebar-bottom">
        <button class="nav-item" @click="noticeOpen = !noticeOpen"><el-icon><Bell /></el-icon><span>通知</span><span v-if="unreadCount" class="unread">{{ unreadCount }}</span></button>
        <button class="nav-item" @click="ElMessage.info('收藏内容会在接口接入后集中显示')"><el-icon><FolderOpened /></el-icon><span>我的收藏</span></button>
        <div v-if="currentUser" class="profile-area">
          <div v-if="profileOpen" class="profile-menu" role="dialog" aria-label="账号详情">
            <div class="profile-menu-head"><div class="avatar avatar-self">{{ initials(currentUser.nickname) }}</div><div><strong>{{ currentUser.nickname }}</strong><span>{{ primaryRole }}</span></div></div>
            <dl><div><dt>用户 ID</dt><dd>{{ currentUser.id }}</dd></div><div><dt>账号状态</dt><dd>{{ accountStatus }}</dd></div></dl>
            <button class="profile-logout" @click="logout">退出登录</button>
          </div>
          <button class="profile-mini profile-button" aria-haspopup="dialog" :aria-expanded="profileOpen" @click="profileOpen = !profileOpen"><div class="avatar avatar-self">{{ initials(currentUser.nickname) }}</div><div><strong>{{ currentUser.nickname }}</strong><small>{{ primaryRole }}</small></div><el-icon><MoreFilled /></el-icon></button>
        </div>
      </div>
    </aside>

    <main>
      <header class="topbar">
        <button class="mobile-menu" aria-label="打开导航" @click="mobileMenuOpen = !mobileMenuOpen"><el-icon><Connection /></el-icon></button>
        <div class="mobile-brand"><span class="brand-mark"><span /></span>心岛</div>
        <div class="search-wrap"><el-icon><Search /></el-icon><input v-model="searchText" aria-label="搜索话题或内容" placeholder="搜索话题、内容或咨询师" /></div>
        <button class="notice-button" aria-label="通知" @click="noticeOpen = !noticeOpen"><el-icon><Bell /></el-icon><span v-if="unreadCount" /></button>
      </header>

      <div v-if="errorMessage" class="inline-error" role="alert">{{ errorMessage }} <button @click="errorMessage = ''"><el-icon><Close /></el-icon></button></div>
      <Transition name="page" mode="out-in"><div :key="activePage">
      <section v-if="activePage === 'home'" class="page home-page">
        <div class="welcome-row"><div><p class="eyebrow">周四，7 月 23 日</p><h1>早上好，{{ currentUser?.nickname || '来到这里的你' }}</h1><p class="intro">不必急着变好。此刻的感受，值得被认真安放。</p></div><button class="primary-button" @click="composerOpen = true"><el-icon><EditPen /></el-icon>写下此刻</button></div>
        <section class="checkin-panel"><div class="checkin-copy"><p>今天的心情如何？</p><h2>先照顾当下，再决定下一步。</h2><div class="mood-options"><button v-for="mood in moods" :key="mood" :class="{ selected: selectedMood === mood }" @click="selectedMood = mood">{{ mood }}</button></div></div><img src="/images/morning-forest.jpg" alt="清晨薄雾中的森林山谷" /></section>
        <div class="content-grid"><section class="feed-section"><div class="section-heading"><div><p class="eyebrow">正在发生</p><h2>倾诉广场</h2></div><button class="text-button" @click="go('community')">查看全部</button></div><div v-if="loading" class="loading-state"><el-icon class="is-loading"><Loading /></el-icon>正在加载内容</div><div v-else-if="!filteredPosts.length" class="empty-state">这里还没有匹配的分享。</div><article v-for="post in filteredPosts.slice(0, 2)" :key="post.id" class="post-card"><div class="post-top"><div class="post-author"><div class="avatar mint">{{ initials(displayName(post)) }}</div><div><strong>{{ displayName(post) }}</strong><small>{{ timeLabel(post.publishedAt) }} · {{ post.moderationStatus === 'PUBLISHED' ? '社区可见' : '审核中' }}</small></div></div><button aria-label="更多操作"><el-icon><MoreFilled /></el-icon></button></div><h3>{{ post.content.slice(0, 42) }}</h3><p>{{ post.content }}</p><div class="post-meta"><span class="mood-tag">{{ emotionLabel(post.emotionTags?.[0]) }}</span><button class="meta-button" @click="toggleLike(post)"><el-icon><StarFilled /></el-icon>{{ post.likeCount }}</button><button class="meta-button" @click="openComments(post)"><el-icon><ChatDotRound /></el-icon>{{ post.commentCount }}</button><button class="meta-button" @click="toggleFavorite(post)">{{ favorited.has(post.id) ? '已收藏' : '收藏' }}</button></div></article></section><aside class="right-rail"><section class="rail-card"><div class="section-heading compact"><h2>给自己一点空间</h2></div><p>试试用 60 秒做一次呼吸停靠。</p><button class="soft-button" @click="ElMessage.info('吸气 4 秒，停留 4 秒，呼气 6 秒，重复 3 次')">开始呼吸练习</button></section><section class="rail-card counselor-card" v-if="counselors[0]"><img src="/images/counselor-portrait.jpg" alt="专业咨询师肖像" /><div><p class="eyebrow">今日可预约</p><h3>{{ counselors[0].displayName || '认证咨询师' }}</h3><p>{{ (counselors[0].expertiseCodes || []).join(' · ') }}</p><div class="rating"><el-icon><StarFilled /></el-icon> {{ counselors[0].ratingAvg || '待评价' }}</div><button class="text-button" @click="go('counselors')">查看时间</button></div></section></aside></div>
      </section>

      <section v-else-if="activePage === 'community'" class="page community-page"><div class="page-title-row"><div><p class="eyebrow">安全表达</p><h1>倾诉广场</h1><p class="intro">每一段分享都被看见，也被清晰的社区边界保护。</p></div><button class="primary-button" @click="composerOpen = true"><el-icon><Plus /></el-icon>发布倾诉</button></div><div class="topic-strip"><button v-for="topic in topics" :key="topic" :class="{ selected: selectedTopic === topic }" @click="selectedTopic = topic">{{ topic }}</button></div><div v-if="!filteredPosts.length" class="empty-state">还没有内容，成为第一个分享的人吧。</div><article v-for="post in filteredPosts" :key="post.id" class="post-card expanded"><div class="post-top"><div class="post-author"><div class="avatar mint">{{ initials(displayName(post)) }}</div><div><strong>{{ displayName(post) }}</strong><small>{{ timeLabel(post.publishedAt) }}</small></div></div><button aria-label="更多操作"><el-icon><MoreFilled /></el-icon></button></div><h2>{{ post.content.slice(0, 60) }}</h2><p>{{ post.content }}</p><div class="post-meta"><span class="mood-tag">{{ emotionLabel(post.emotionTags?.[0]) }}</span><button class="meta-button" @click="toggleLike(post)"><el-icon><StarFilled /></el-icon>{{ post.likeCount }}</button><button class="meta-button" @click="openComments(post)"><el-icon><ChatDotRound /></el-icon>{{ post.commentCount }} 条回应</button><button class="meta-button" @click="toggleFavorite(post)">{{ favorited.has(post.id) ? '已收藏' : '收藏' }}</button></div></article></section>

      <section v-else-if="activePage === 'counselors'" class="page counselors-page"><div class="page-title-row"><div><p class="eyebrow">专业支持</p><h1>找到合适的咨询师</h1><p class="intro">查看认证信息、擅长领域和真实可预约时间。</p></div></div><div v-if="!counselors.length" class="empty-state">暂时没有可展示的咨询师资料。</div><div v-else class="counselor-layout"><article class="counselor-feature"><img src="/images/counselor-feature.jpg" alt="认证咨询师" /><div><p class="eyebrow">认证咨询师</p><h2>{{ counselors[0].displayName || '认证咨询师' }}</h2><p>{{ counselors[0].introduction || '资料正在完善中。' }}</p><div class="rating"><el-icon><StarFilled /></el-icon> {{ counselors[0].ratingAvg || '待评价' }}</div><button class="primary-button" @click="ElMessage.info('请先选择咨询师的可预约时间')">查看可预约时间</button></div></article><div class="specialty-panel"><h2>按议题筛选</h2><button v-for="specialty in ['焦虑与压力', '关系与沟通', '自我成长', '情绪低落']" :key="specialty" @click="ElMessage.info(`筛选：${specialty}`)">{{ specialty }}</button><hr /><p>每次咨询均为独立的文字会话。平台不提供医疗诊断或紧急救援。</p></div></div></section>

      <AssessmentWorkspace v-else-if="activePage === 'assessments'" />

      <section v-else-if="activePage === 'messages'" class="page messages-page"><div class="page-title-row"><div><p class="eyebrow">会话管理</p><h1>消息</h1><p class="intro">普通私信需经对方同意后建立会话。匿名会话仅显示双方别名。</p></div></div><div class="message-layout"><div class="conversation-list"><div v-if="!conversations.length" class="empty-state">暂无会话</div><button v-for="conversation in conversations" :key="conversation.id" class="conversation" :class="{ active: activeConversationId === conversation.id }" @click="selectConversation(conversation)"><div class="avatar mint">{{ initials(conversation.otherUserId ? `成员 ${conversation.otherUserId}` : '匿') }}</div><div><strong>{{ conversation.otherUserId ? `成员 ${conversation.otherUserId}` : '匿名会话' }}</strong><p>会话状态：{{ conversation.status }}</p></div><time>{{ timeLabel(conversation.lastMessageAt) }}</time></button></div><div v-if="activeConversation" class="message-panel"><div class="message-history"><div v-for="message in messages" :key="message.id" class="message-line" :class="{ own: String(message.senderId) === String(currentUser?.id) }"><span>{{ message.body || message.content }}</span><small>{{ timeLabel(message.sentAt) }}</small></div><div v-if="!messages.length" class="empty-state">从一句真诚的问候开始。</div></div><form class="message-composer" @submit.prevent="sendMessage"><input v-model="messageText" maxlength="5000" placeholder="写下想说的话" aria-label="消息内容" /><button class="primary-button" :disabled="!messageText.trim()" aria-label="发送消息"><el-icon><Message /></el-icon>发送</button></form></div><div v-else class="message-placeholder"><el-icon><Message /></el-icon><h2>选择一个会话</h2><p>在这里继续一段被尊重的交流。</p></div></div></section>
      </div></Transition>
      <button v-if="activePage === 'messages'" class="request-fab" @click="requestOpen = true"><el-icon><Plus /></el-icon>发起私信请求</button>
    </main>

    <transition name="fade"><div v-if="noticeOpen" class="notification-popover"><div class="popover-heading"><h2>通知</h2><button aria-label="关闭通知" @click="noticeOpen = false"><el-icon><Close /></el-icon></button></div><div v-if="!notifications.length" class="empty-state">暂无通知</div><button v-for="notification in notifications.slice(0, 8)" :key="notification.id" class="notification" :class="{ unread: !notification.readAt }"><span /><p><strong>{{ notification.title }}</strong><br />{{ notification.content }}<br /><small>{{ timeLabel(notification.createdAt) }}</small></p></button><button v-if="unreadCount" class="text-button" @click="markAllRead">全部标为已读</button></div></transition>
    <transition name="fade"><div v-if="published" class="success-toast">已发布。内容如命中敏感规则，将先进入人工复核。</div></transition>

    <el-dialog v-model="composerOpen" width="min(560px, calc(100vw - 32px))" :show-close="false"><template #header><div class="dialog-head"><div><p class="eyebrow">安全表达</p><h2>写下此刻</h2></div><button aria-label="关闭" @click="composerOpen = false"><el-icon><Close /></el-icon></button></div></template><el-input v-model="postText" type="textarea" :rows="7" resize="none" maxlength="800" show-word-limit placeholder="想说些什么？你可以选择匿名发布。" /><div class="composer-options"><label>此刻心情</label><button v-for="mood in moods" :key="mood" :class="{ selected: selectedMood === mood }" @click="selectedMood = mood">{{ mood }}</button></div><template #footer><div class="dialog-footer"><span>发布前请避免留下可识别的个人信息。</span><button class="primary-button" :disabled="!postText.trim()" @click="publish">发布</button></div></template></el-dialog>
    <el-dialog v-model="authOpen" width="min(440px, calc(100vw - 32px))" :close-on-click-modal="false" :show-close="false"><div class="auth-panel"><p class="eyebrow">欢迎来到心岛</p><h2>{{ authMode === 'login' ? '登录你的空间' : '创建一个心岛账号' }}</h2><p class="intro">账号用于保存你的分享、会话和通知。</p><el-form @submit.prevent="submitAuth"><el-input v-if="authMode === 'register'" v-model="authForm.nickname" placeholder="昵称" maxlength="50" /><el-input v-model="authForm.email" type="email" placeholder="邮箱" autocomplete="email" /><el-input v-model="authForm.password" type="password" show-password placeholder="密码（至少 8 位）" :autocomplete="authMode === 'login' ? 'current-password' : 'new-password'" /><button type="submit" class="primary-button auth-submit" :disabled="authLoading || !authForm.email || !authForm.password"><el-icon v-if="authLoading" class="is-loading"><Loading /></el-icon>{{ authLoading ? '处理中' : authMode === 'login' ? '登录' : '注册并登录' }}</button></el-form><button class="text-button auth-switch" @click="authMode = authMode === 'login' ? 'register' : 'login'">{{ authMode === 'login' ? '还没有账号？注册' : '已有账号？登录' }}</button></div></el-dialog>
    <el-dialog v-model="commentsOpen" width="min(560px, calc(100vw - 32px))" title="回应"><div class="comment-list"><div v-if="!comments.length" class="empty-state">还没有回应。</div><div v-for="comment in comments" :key="comment.id" class="comment-item"><div class="avatar mint">{{ initials(comment.anonymous ? '匿' : `成员 ${comment.authorId}`) }}</div><div><strong>{{ comment.anonymous ? '匿名成员' : `成员 ${comment.authorId}` }}</strong><p>{{ comment.content }}</p><small>{{ timeLabel(comment.publishedAt) }}</small></div></div></div><form class="comment-composer" @submit.prevent="submitComment"><input v-model="commentText" maxlength="5000" placeholder="写下温和的回应" aria-label="回应内容" /><button class="primary-button" :disabled="!commentText.trim()">回应</button></form></el-dialog>
    <el-dialog v-model="requestOpen" width="min(440px, calc(100vw - 32px))" title="私信请求"><div class="request-form"><p class="intro">对方接受后，双方才会建立普通私信会话。</p><div v-if="messageRequests.length" class="request-list"><div v-for="request in messageRequests" :key="request.id" class="request-item"><div><strong>来自成员 {{ request.senderId }}</strong><p>{{ request.greeting }}</p></div><div class="request-actions"><button class="soft-button" @click="acceptRequest(request)">接受</button><button class="text-button" @click="rejectRequest(request)">拒绝</button></div></div></div><el-input v-model="requestRecipientId" inputmode="numeric" placeholder="对方用户 ID" /><el-input v-model="requestGreeting" type="textarea" :rows="4" maxlength="1000" placeholder="先说一句问候" /><button class="primary-button" :disabled="!requestRecipientId || !requestGreeting.trim()" @click="submitRequest">提交请求</button></div></el-dialog>
  </div>
</template>
