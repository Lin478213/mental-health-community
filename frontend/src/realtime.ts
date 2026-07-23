import { getAccessToken } from './api'
import type { DirectMessageEvent, RealtimeMessageFrame } from './types'

export type RealtimeState = 'idle' | 'connecting' | 'connected' | 'closed' | 'disposed'

export interface RealtimeClientOptions {
  url?: string
  token?: string | (() => string | null)
  reconnect?: boolean
  reconnectDelayMs?: number
  maxReconnectDelayMs?: number
  onConnect?: () => void
  onMessage?: (message: DirectMessageEvent, frame: RealtimeMessageFrame) => void
  onFrame?: (frame: RealtimeMessageFrame) => void
  onDisconnect?: (event: CloseEvent) => void
  onError?: (error: Event | Error) => void
}
export interface RealtimeClient {
  readonly state: RealtimeState
  connect(): Promise<void>
  subscribeMessages(): void
  sendDirectMessage(conversationId: string | number, content: string, clientMessageId?: string): string
  disconnect(): void
  dispose(): void
}

const DEFAULT_RECONNECT_DELAY = 1000
const DEFAULT_MAX_RECONNECT_DELAY = 30000

function defaultWebSocketUrl(): string {
  if (typeof window === 'undefined') return 'ws://localhost/api/ws'
  const protocol = window.location.protocol === 'https:' ? 'wss:' : 'ws:'
  return `${protocol}//${window.location.host}/api/ws`
}

function escapeHeader(value: string): string {
  return value.replace(/\\/g, '\\\\').replace(/\r/g, '\\r').replace(/\n/g, '\\n').replace(/:/g, '\\c')
}

function randomMessageId(): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') return crypto.randomUUID()
  return `${Date.now()}-${Math.random().toString(16).slice(2)}`
}

function frame(command: string, headers: Record<string, string> = {}, body = ''): string {
  const headerLines = Object.entries(headers).map(([key, value]) => `${key}:${escapeHeader(value)}`)
  return `${command}\n${headerLines.join('\n')}\n\n${body}\0`
}

function parseHeaders(lines: string[]): Record<string, string> {
  const headers: Record<string, string> = {}
  for (const line of lines) {
    const separator = line.indexOf(':')
    if (separator <= 0) continue
    const key = line.slice(0, separator)
    const value = line.slice(separator + 1)
      .replace(/\\c/g, ':').replace(/\\n/g, '\n').replace(/\\r/g, '\r').replace(/\\\\/g, '\\')
    headers[key] = value
  }
  return headers
}

function parseFrame(raw: string): RealtimeMessageFrame | null {
  const normalized = raw.replace(/^\r?\n+/, '')
  const headerEnd = normalized.indexOf('\n\n')
  if (headerEnd < 0) return null
  const lines = normalized.slice(0, headerEnd).split(/\r?\n/)
  const command = lines.shift() || ''
  const headers = parseHeaders(lines)
  const body = normalized.slice(headerEnd + 2)
  let data: unknown
  if (body) {
    try { data = JSON.parse(body) as unknown } catch { data = undefined }
  }
  return { command, headers, body, data }
}

export function createRealtimeClient(options: RealtimeClientOptions = {}): RealtimeClient {
  const reconnect = options.reconnect ?? true
  const reconnectDelay = Math.max(0, options.reconnectDelayMs ?? DEFAULT_RECONNECT_DELAY)
  const maxReconnectDelay = Math.max(reconnectDelay, options.maxReconnectDelayMs ?? DEFAULT_MAX_RECONNECT_DELAY)
  let socket: WebSocket | null = null
  let currentState: RealtimeState = 'idle'
  let disposed = false
  let manuallyClosed = false
  let reconnectTimer: number | undefined
  let reconnectAttempt = 0
  let receiveBuffer = ''
  let connectPromise: Promise<void> | null = null
  let resolveConnect: (() => void) | null = null
  let rejectConnect: ((reason?: unknown) => void) | null = null

  const tokenValue = (): string | null => {
    const value = typeof options.token === 'function' ? options.token() : options.token
    return value ?? getAccessToken()
  }

  const failConnection = (reason: unknown): void => {
    rejectConnect?.(reason)
    resolveConnect = null
    rejectConnect = null
    connectPromise = null
  }

  const notifyFrame = (parsed: RealtimeMessageFrame): void => {
    options.onFrame?.(parsed)
    if (parsed.command === 'MESSAGE' && parsed.data && typeof parsed.data === 'object') {
      options.onMessage?.(parsed.data as DirectMessageEvent, parsed)
    }
  }

  const receive = (chunk: string): void => {
    receiveBuffer += chunk
    let frameEnd = receiveBuffer.indexOf('\0')
    while (frameEnd >= 0) {
      const raw = receiveBuffer.slice(0, frameEnd)
      receiveBuffer = receiveBuffer.slice(frameEnd + 1)
      const parsed = parseFrame(raw)
      if (parsed) {
        notifyFrame(parsed)
        if (parsed.command === 'CONNECTED') {
          currentState = 'connected'
          reconnectAttempt = 0
          subscribeMessages()
          resolveConnect?.()
          resolveConnect = null
          rejectConnect = null
          connectPromise = null
          options.onConnect?.()
        } else if (parsed.command === 'ERROR') {
          const error = new Error(parsed.body || parsed.headers.message || 'STOMP server error')
          options.onError?.(error)
          failConnection(error)
          socket?.close()
        }
      }
      frameEnd = receiveBuffer.indexOf('\0')
    }
  }

  const scheduleReconnect = (): void => {
    if (disposed || manuallyClosed || !reconnect || reconnectTimer !== undefined) return
    const delay = Math.min(maxReconnectDelay, reconnectDelay * 2 ** reconnectAttempt)
    reconnectAttempt += 1
    reconnectTimer = window.setTimeout(() => {
      reconnectTimer = undefined
      void connect().catch(() => undefined)
    }, delay)
  }

  const connect = (): Promise<void> => {
    if (disposed) return Promise.reject(new Error('Realtime client has been disposed'))
    if (currentState === 'connected') return Promise.resolve()
    if (connectPromise) return connectPromise
    manuallyClosed = false
    currentState = 'connecting'
    connectPromise = new Promise<void>((resolve, reject) => {
      resolveConnect = resolve
      rejectConnect = reject
      const token = tokenValue()
      if (!token) {
        const error = new Error('An access token is required for STOMP CONNECT')
        currentState = 'closed'
        failConnection(error)
        options.onError?.(error)
        return
      }
      try {
        socket = new WebSocket(options.url || defaultWebSocketUrl())
        socket.onopen = () => {
          socket?.send(frame('CONNECT', {
            'accept-version': '1.2',
            host: typeof window === 'undefined' ? 'localhost' : window.location.host,
            Authorization: `Bearer ${tokenValue() || token}`,
            'heart-beat': '10000,10000',
          }))
        }
        socket.onmessage = (event: MessageEvent<string>) => receive(typeof event.data === 'string' ? event.data : String(event.data))
        socket.onerror = (event) => options.onError?.(event)
        socket.onclose = (event) => {
          currentState = disposed ? 'disposed' : 'closed'
          failConnection(new Error(`WebSocket closed before STOMP CONNECT (${event.code})`))
          options.onDisconnect?.(event)
          scheduleReconnect()
        }
      } catch (error) {
        currentState = 'closed'
        failConnection(error)
        options.onError?.(error instanceof Error ? error : new Error(String(error)))
      }
    })
    return connectPromise
  }

  const subscribeMessages = (): void => {
    if (currentState !== 'connected' || !socket) return
    socket.send(frame('SUBSCRIBE', { id: 'messages', destination: '/user/queue/messages', ack: 'auto' }))
  }

  const sendDirectMessage = (conversationId: string | number, content: string, clientMessageId = randomMessageId()): string => {
    if (currentState !== 'connected' || !socket) throw new Error('Realtime client is not connected')
    const body = JSON.stringify({ clientMessageId, content })
    socket.send(frame('SEND', {
      destination: `/app/conversations/${encodeURIComponent(String(conversationId))}/messages`,
      'content-type': 'application/json',
      'content-length': String(new TextEncoder().encode(body).length),
    }, body))
    return clientMessageId
  }

  const disconnect = (): void => {
    manuallyClosed = true
    if (reconnectTimer !== undefined) window.clearTimeout(reconnectTimer)
    reconnectTimer = undefined
    if (socket && socket.readyState === WebSocket.OPEN) socket.send(frame('DISCONNECT', { receipt: 'disconnect' }))
    socket?.close()
    socket = null
    currentState = disposed ? 'disposed' : 'closed'
  }

  const dispose = (): void => {
    disposed = true
    disconnect()
    currentState = 'disposed'
  }

  return {
    get state() { return currentState },
    connect,
    subscribeMessages,
    sendDirectMessage,
    disconnect,
    dispose,
  }
}
