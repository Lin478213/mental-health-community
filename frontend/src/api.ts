import type {
  Comment,
  CommentsOptions,
  Conversation,
  ConversationRequest,
  ConversationsOptions,
  Counselor,
  CounselorsOptions,
  CreateCommentInput,
  CreatePostInput,
  CreateRequestInput,
  FileUpload,
  Id,
  LoginInput,
  LoginResponse,
  Message,
  MessagesOptions,
  Notification,
  NotificationTarget,
  NotificationsOptions,
  Post,
  PostsOptions,
  RegisterInput,
  RequestsOptions,
  User,
  UserProfile,
  AssessmentResult,
  AssessmentResultSummary,
  AssessmentScale,
  AssessmentSubmissionInput,
} from './types'

export type * from './types'

const configuredBaseUrl = (import.meta as ImportMeta & { env?: { VITE_API_BASE_URL?: string } }).env?.VITE_API_BASE_URL
const API_BASE_URL = (configuredBaseUrl || '/api').replace(/\/$/, '')

// Access JWTs stay in memory. A page reload can recover through the HttpOnly refresh cookie.
let accessToken: string | null = null
let refreshPromise: Promise<boolean> | null = null

export function getAccessToken(): string | null {
  return accessToken
}

export function setAccessToken(token: string | null): void {
  accessToken = token
}

export function clearAccessToken(): void {
  setAccessToken(null)
}

export class ApiError extends Error {
  readonly status: number
  readonly code?: string
  readonly traceId?: string
  readonly details?: unknown

  constructor(message: string, status: number, code?: string, traceId?: string, details?: unknown) {
    super(message)
    this.name = 'ApiError'
    this.status = status
    this.code = code
    this.traceId = traceId
    this.details = details
  }
}

interface RequestOptions extends Omit<RequestInit, 'body'> {
  body?: unknown
}

interface Envelope {
  code: string
  message?: string
  data?: unknown
  traceId?: string
}

type RecordValue = Record<string, unknown>

interface ModerationActionInput {
  action: string
  reason: string
}

interface CrisisNoteInput {
  content: string
  escalate: boolean
}

interface ApplicationReviewInput {
  action: string
  reviewNote: string
}

function isEnvelope(value: unknown): value is Envelope {
  return typeof value === 'object' && value !== null && 'code' in value && 'data' in value
}

function queryString(values: object): string {
  const params = new URLSearchParams()
  for (const [key, value] of Object.entries(values as Record<string, string | number | boolean | undefined>)) {
    if (value !== undefined && value !== '') params.set(key, String(value))
  }
  const result = params.toString()
  return result ? `?${result}` : ''
}

function pathId(value: Id): string {
  return encodeURIComponent(String(value))
}

function jsonBody(body: unknown): BodyInit | undefined {
  if (body === undefined) return undefined
  if (typeof body === 'string' || body instanceof FormData || body instanceof Blob || body instanceof URLSearchParams) {
    return body
  }
  return JSON.stringify(body)
}

async function parseResponse(response: Response): Promise<unknown> {
  if (response.status === 204) return undefined
  const text = await response.text()
  if (!text) return undefined
  try {
    return JSON.parse(text) as unknown
  } catch {
    return text
  }
}

async function performRefresh(): Promise<boolean> {
  try {
    const response = await fetch(`${API_BASE_URL}/auth/refresh`, {
      method: 'POST',
      credentials: 'include',
      headers: { Accept: 'application/json' },
    })
    const payload = await parseResponse(response)
    if (!response.ok || !isEnvelope(payload) || payload.code !== 'OK' || !isLoginResponse(payload.data)) {
      return false
    }
    setAccessToken(payload.data.accessToken)
    return true
  } catch {
    return false
  }
}

async function refreshAccessToken(): Promise<boolean> {
  if (!refreshPromise) {
    refreshPromise = performRefresh().finally(() => {
      refreshPromise = null
    })
  }
  return refreshPromise
}

async function request<T>(path: string, options: RequestOptions = {}, canRefresh = true): Promise<T> {
  const { body, headers: suppliedHeaders, ...init } = options
  const headers = new Headers(suppliedHeaders)
  const serializedBody = jsonBody(body)
  if (serializedBody !== undefined && !(body instanceof FormData) && !headers.has('Content-Type')) {
    headers.set('Content-Type', 'application/json')
  }
  headers.set('Accept', 'application/json')
  if (accessToken && !headers.has('Authorization')) headers.set('Authorization', `Bearer ${accessToken}`)

  const response = await fetch(`${API_BASE_URL}${path}`, {
    ...init,
    body: serializedBody,
    credentials: 'include',
    headers,
  })

  if (response.status === 401 && canRefresh && path !== '/auth/refresh') {
    if (await refreshAccessToken()) return request<T>(path, options, false)
  }

  const payload = await parseResponse(response)
  if (!response.ok) {
    const envelope = isEnvelope(payload) ? payload : undefined
    throw new ApiError(
      envelope?.message || (typeof payload === 'string' ? payload : `Request failed with status ${response.status}`),
      response.status,
      envelope?.code,
      envelope?.traceId,
      payload,
    )
  }
  if (isEnvelope(payload)) {
    if (payload.code !== 'OK') {
      throw new ApiError(payload.message || 'Request failed', response.status, payload.code, payload.traceId, payload.data)
    }
    return payload.data as T
  }
  return payload as T
}

function isLoginResponse(value: unknown): value is LoginResponse {
  return typeof value === 'object' && value !== null && typeof (value as LoginResponse).accessToken === 'string'
}

export const api = {
  async register(input: RegisterInput): Promise<User> {
    return request<User>('/auth/register', { method: 'POST', body: input })
  },

  async login(input: LoginInput): Promise<LoginResponse> {
    const result = await request<LoginResponse>('/auth/login', { method: 'POST', body: input })
    setAccessToken(result.accessToken)
    return result
  },

  async logout(): Promise<void> {
    try {
      await request<void>('/auth/logout', { method: 'POST' })
    } finally {
      clearAccessToken()
    }
  },

  me(): Promise<UserProfile> {
    return request<UserProfile>('/users/me')
  },

  posts(options: PostsOptions = {}): Promise<Post[]> {
    return request<Post[]>(`/posts${queryString(options)}`)
  },

  createPost(input: CreatePostInput): Promise<Post> {
    return request<Post>('/posts', { method: 'POST', body: { anonymous: false, ...input } })
  },

  comments(postId: Id, options: CommentsOptions = {}): Promise<Comment[]> {
    return request<Comment[]>(`/posts/${pathId(postId)}/comments${queryString(options)}`)
  },

  comment(postId: Id, input: CreateCommentInput): Promise<Comment> {
    return request<Comment>(`/posts/${pathId(postId)}/comments`, { method: 'POST', body: { anonymous: false, ...input } })
  },

  like(postId: Id, enabled = true): Promise<void> {
    return request<void>(`/posts/${pathId(postId)}/like`, { method: enabled ? 'PUT' : 'DELETE' })
  },

  unlike(postId: Id): Promise<void> {
    return request<void>(`/posts/${pathId(postId)}/like`, { method: 'DELETE' })
  },

  favorite(postId: Id, enabled = true): Promise<void> {
    return request<void>(`/posts/${pathId(postId)}/favorite`, { method: enabled ? 'PUT' : 'DELETE' })
  },

  unfavorite(postId: Id): Promise<void> {
    return request<void>(`/posts/${pathId(postId)}/favorite`, { method: 'DELETE' })
  },

  follow(userId: Id, enabled = true): Promise<void> {
    return request<void>(`/users/${pathId(userId)}/follow`, { method: enabled ? 'PUT' : 'DELETE' })
  },

  deletePost(postId: Id): Promise<void> {
    return request<void>(`/posts/${pathId(postId)}`, { method: 'DELETE' })
  },

  deleteComment(commentId: Id): Promise<void> {
    return request<void>(`/comments/${pathId(commentId)}`, { method: 'DELETE' })
  },

  topics(keyword?: string, limit?: number): Promise<string[]> {
    return request<string[]>(`/topics${queryString({ keyword, limit })}`)
  },

  conversations(options: ConversationsOptions = {}): Promise<Conversation[]> {
    return request<Conversation[]>(`/conversations${queryString(options)}`)
  },

  messages(conversationId: Id, options: MessagesOptions = {}): Promise<Message[]> {
    return request<Message[]>(`/conversations/${pathId(conversationId)}/messages${queryString(options)}`)
  },

  requests(options: RequestsOptions = {}): Promise<ConversationRequest[]> {
    return request<ConversationRequest[]>(`/conversations/requests${queryString(options)}`)
  },

  createRequest(input: CreateRequestInput): Promise<ConversationRequest> {
    return request<ConversationRequest>('/conversations/requests', { method: 'POST', body: input })
  },

  acceptRequest(requestId: Id): Promise<Conversation> {
    return request<Conversation>(`/conversations/requests/${pathId(requestId)}/accept`, { method: 'POST' })
  },

  rejectRequest(requestId: Id): Promise<void> {
    return request<void>(`/conversations/requests/${pathId(requestId)}/reject`, { method: 'POST' })
  },

  notifications(options: NotificationsOptions = {}): Promise<Notification[]> {
    return request<Notification[]>(`/notifications${queryString(options)}`)
  },

  markAllNotificationsRead(): Promise<void> {
    return request<void>('/notifications/read-all', { method: 'POST' })
  },

  markNotificationRead(notificationId: Id): Promise<void> {
    return request<void>(`/notifications/${pathId(notificationId)}/read`, { method: 'POST' })
  },

  unreadNotificationCount(): Promise<number> {
    return request<number>('/notifications/unread-count')
  },

  unreadCount(): Promise<number> {
    return this.unreadNotificationCount()
  },

  notificationTarget(notificationId: Id): Promise<NotificationTarget> {
    return request<NotificationTarget>(`/notifications/${pathId(notificationId)}/target`)
  },

  counselors(options: CounselorsOptions = {}): Promise<Counselor[]> {
    return request<Counselor[]>(`/counselors${queryString(options)}`)
  },

  assessmentScales(): Promise<AssessmentScale[]> {
    return request<AssessmentScale[]>('/assessments/scales')
  },

  assessmentScale(code: string): Promise<AssessmentScale> {
    return request<AssessmentScale>(`/assessments/scales/${encodeURIComponent(code)}`)
  },

  submitAssessment(input: AssessmentSubmissionInput, idempotencyKey: string = crypto.randomUUID()): Promise<AssessmentResult> {
    return request<AssessmentResult>('/assessments/submissions', {
      method: 'POST',
      headers: { 'Idempotency-Key': idempotencyKey },
      body: input,
    })
  },

  assessmentResults(limit = 20): Promise<AssessmentResultSummary[]> {
    return request<AssessmentResultSummary[]>(`/assessments/results${queryString({ limit })}`)
  },

  assessmentResult(resultId: Id): Promise<AssessmentResult> {
    return request<AssessmentResult>(`/assessments/results/${pathId(resultId)}`)
  },

  retryAssessmentInterpretation(resultId: Id): Promise<AssessmentResult> {
    return request<AssessmentResult>(`/assessments/results/${pathId(resultId)}/interpretation`, { method: 'POST' })
  },

  deleteAssessmentResult(resultId: Id): Promise<void> {
    return request<void>(`/assessments/results/${pathId(resultId)}`, { method: 'DELETE' })
  },

  adminDashboard(): Promise<RecordValue> {
    return request<RecordValue>('/admin/dashboard')
  },

  moderationQueue(status?: string): Promise<RecordValue[]> {
    return request<RecordValue[]>(`/moderation/queue${queryString({ status })}`)
  },

  adminUsers(status?: string, role?: string): Promise<RecordValue[]> {
    return request<RecordValue[]>(`/admin/users${queryString({ status, role })}`)
  },

  adminVolunteerApplications(status?: string): Promise<RecordValue[]> {
    return request<RecordValue[]>(`/admin/volunteer-applications${queryString({ status })}`)
  },

  adminCounselorApplications(status?: string): Promise<RecordValue[]> {
    return request<RecordValue[]>(`/admin/counselor-applications${queryString({ status })}`)
  },

  adminReports(): Promise<RecordValue[]> {
    return request<RecordValue[]>('/moderation/queue')
  },

  crisisEvents(status?: string): Promise<RecordValue[]> {
    return request<RecordValue[]>(`/crisis-events${queryString({ status })}`)
  },

  adminAuditLogs(actorId?: Id, resourceType?: string): Promise<RecordValue[]> {
    return request<RecordValue[]>(`/admin/audit-logs${queryString({ actorId, resourceType })}`)
  },

  moderationAction(caseId: Id, input: ModerationActionInput): Promise<RecordValue> {
    return request<RecordValue>(`/moderation/items/${pathId(caseId)}/actions`, { method: 'POST', body: input })
  },

  crisisNote(eventId: Id, input: CrisisNoteInput): Promise<RecordValue> {
    return request<RecordValue>(`/crisis-events/${pathId(eventId)}/notes`, { method: 'POST', body: input })
  },

  reviewCounselorApplication(applicationId: Id, input: ApplicationReviewInput): Promise<RecordValue> {
    return request<RecordValue>(`/admin/counselor-applications/${pathId(applicationId)}/actions`, { method: 'POST', body: input })
  },

  reviewVolunteerApplication(applicationId: Id, input: ApplicationReviewInput): Promise<RecordValue> {
    return request<RecordValue>(`/admin/volunteer-applications/${pathId(applicationId)}/actions`, { method: 'POST', body: input })
  },

  uploadImage(file: File): Promise<FileUpload> {
    const body = new FormData()
    body.append('file', file)
    return request<FileUpload>('/files/images', { method: 'POST', body })
  },
}

export default api

export { createRealtimeClient } from './realtime'
