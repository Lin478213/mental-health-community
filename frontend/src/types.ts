export type Id = string | number

export interface ApiResponse<T> {
  code: string
  message: string
  data: T
  traceId: string
  timestamp: string
}

export interface User {
  id: string
  nickname: string
  status: string
  roles: string[]
  mustChangePassword: boolean
}

export interface UserProfile extends User {
  avatarFileId: string | null
  bio: string | null
}

export interface RegisterInput {
  email: string
  password: string
  nickname?: string
}

export interface LoginInput {
  email: string
  password: string
}

export interface LoginResponse {
  accessToken: string
  expiresIn: number
  user: User
  mustChangePassword: boolean
}

export interface Post {
  id: string
  authorId: string | null
  content: string
  visibility: string
  moderationStatus: string
  anonymous: boolean
  publishedAt: string | null
  likeCount: number
  commentCount: number
  favoriteCount: number
  imageFileIds: string[]
  topics: string[]
  emotionTags: string[]
}

export interface CreatePostInput {
  content: string
  anonymous?: boolean
  topics?: string[]
  emotionTags?: string[]
  imageFileIds?: Id[]
}

export interface Comment {
  id: string
  postId: string
  authorId: string | null
  content: string
  anonymous: boolean
  publishedAt: string
}

export interface CreateCommentInput {
  content: string
  anonymous?: boolean
}

export interface PostsOptions {
  topic?: string
  limit?: number
}

export interface CommentsOptions {
  limit?: number
}

export interface Conversation {
  id: string
  status: string
  otherUserId: number | null
  lastSeq: number
  lastMessageAt: string | null
}

export interface Message {
  id: string
  senderId: number
  clientMessageId: string
  seq: number
  body: string
  sentAt: string
}

export interface ConversationRequest {
  id: string
  senderId: number
  recipientId: number
  greeting: string
  status: string
  createdAt: string
}

export interface ConversationsOptions {
  type?: 'DIRECT' | string
}

export interface RequestsOptions {
  status?: string
}

export interface MessagesOptions {
  cursor?: string | number
  limit?: number
}

export interface CreateRequestInput {
  recipientId: Id
  greeting: string
}

export interface Notification {
  id: string
  type: string
  actorId: number | null
  resourceType: string
  resourceId: string
  targetRef: string
  title: string
  content: string
  readAt: string | null
  createdAt: string
}

export interface NotificationsOptions {
  cursor?: string | number
  limit?: number
  unreadOnly?: boolean
}

export interface NotificationTarget {
  resourceType: string
  resourceId: string
  targetRef: string
}

export interface Counselor {
  id: string
  displayName: string
  nickname?: string
  introduction: string
  verificationStatus: string
  ratingAvg: number
  ratingCount: number
  rating?: number | string
  expertiseCodes: string[]
}

export interface CounselorsOptions {
  specialty?: string
  page?: number
  size?: number
}

export interface FileUpload {
  id: string
  purpose: string
  mimeType: string
  size: number
  status: string
}

export interface DirectMessageEvent {
  messageId: string
  clientMessageId: string
  conversationId: string
  senderId: number
  content: string
  createdAt: string
  traceId: string
}

export interface RealtimeMessageFrame {
  command: string
  headers: Record<string, string>
  body: string
  data?: unknown
}

export interface AssessmentOption {
  value: number
  label: string
}

export interface AssessmentQuestion {
  code: string
  position: number
  text: string
  riskSensitive: boolean
}

export interface AssessmentScale {
  code: string
  version: string
  scoringVersion: string
  name: string
  description: string
  recallPeriod: string
  estimatedMinutes: number
  source: string
  higherIsBetter: boolean
  questions: AssessmentQuestion[]
  options: AssessmentOption[]
}

export interface AssessmentInterpretation {
  summary: string
  disclaimer: string
  suggestions: string[]
  seekProfessionalHelpWhen: string[]
}

export interface AssessmentResult {
  id: string
  scaleCode: string
  scaleVersion: string
  scoringVersion: string
  answers: Record<string, number>
  rawScore: number
  standardizedScore: number | null
  severityCode: string
  severityLabel: string
  riskLevel: 'NONE' | 'HIGH'
  riskMessage: string | null
  interpretationStatus: 'PENDING' | 'INTERPRETING' | 'READY' | 'FALLBACK' | 'FAILED'
  interpretation: AssessmentInterpretation | null
  interpretationModel: string | null
  promptVersion: string | null
  completedAt: string
}

export interface AssessmentResultSummary {
  id: string
  scaleCode: string
  scaleVersion: string
  scoringVersion: string
  rawScore: number
  standardizedScore: number | null
  severityCode: string
  severityLabel: string
  riskLevel: 'NONE' | 'HIGH'
  interpretationStatus: 'PENDING' | 'INTERPRETING' | 'READY' | 'FALLBACK' | 'FAILED'
  completedAt: string
}

export interface AssessmentSubmissionInput {
  scaleCode: string
  scaleVersion: string
  answers: Record<string, number>
}
