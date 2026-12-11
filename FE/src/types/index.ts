export type UserRole = 
  | 'employee'        // Người dùng nội bộ (Hỏi BlueAI)
  | 'customers'       // Trung tâm Dữ liệu Khách hàng 360° (Customer Hub)
  | 'sales_copilot'   // Sales / CSKH Copilot (Trợ lý bán hàng)
  | 'knowledge_owner' // Quản lý tài liệu (Tài liệu nội bộ / RAG Admin)
  | 'studio'          // Thiết kế và phát hành chatbot
  | 'admin'           // Quản trị viên hệ thống (System & Security Admin)
  | 'gemini_usage'    // Theo dõi token Gemini
  | 'reseller'        // Đại lý B2B (Cổng đại lý)
  | 'b2c_customer';   // Khách hàng B2C (Cổng hỗ trợ khách hàng)

export type ConfidenceLevel = 'confirmed' | 'context' | 'inferred' | 'proposal' | 'ungrounded' | 'danger' | 'dialog' | 'context_confirmation';

export type AIStreamStatus = 'idle' | 'searching' | 'tool_calling' | 'streaming' | 'complete' | 'abstained' | 'error';

export interface ChatError {
  category: 'language' | 'quota' | 'network' | 'service' | 'access';
  /** Diagnostics only; ordinary users must never see an upstream error code. */
  code?: string;
}

export interface Citation {
  id: string;
  sourceId: string;
  title: string;
  section: string;
  version: string;
  effectiveDate: string;
  expiryDate?: string;
  owner: string;
  scope: string;
  snippet: string;
  status: 'valid' | 'expiring_soon' | 'expired' | 'scope_mismatch';
}

export type MessageFeedbackRating = 'up' | 'down';

export interface ChatMessage {
  id: string;
  sender: 'user' | 'assistant' | 'system';
  content: string;
  timestamp: string;
  confidence?: ConfidenceLevel;
  feedback?: MessageFeedbackRating | null;
  error?: ChatError;
  citations?: Citation[];
  contextSources?: ConversationContextReference[];
  toolsUsed?: string[];
  hitlAction?: {
    actionType: 'refund' | 'cancel_order' | 'change_package';
    title: string;
    amount?: string;
    targetOrder: string;
    status: 'pending_review' | 'approved' | 'rejected';
    policyRef: string;
  };
  suggestedFollowUps?: string[];
}

export interface ChatSession {
  id: string;
  /** Server id is available after the first message for locally-created tabs. */
  conversationId?: string;
  title: string;
  role: UserRole;
  category: 'today' | 'last_7_days' | 'older';
  isPinned?: boolean;
  messages: ChatMessage[];
  updatedAt: string;
  contextMode?: 'CURRENT_CONVERSATION' | 'LINKED_CONVERSATIONS' | 'RELEVANT_HISTORY';
}

export interface ConversationContextReference {
  type: 'LINKED_CONVERSATION' | 'RELATED_HISTORY' | 'USER_MEMORY' | string;
  conversationId?: string;
  title: string;
  memoryKey?: string;
}

export interface CustomerData {
  id: string;
  name: string;
  phone: string;
  email: string;
  tier: 'Diamond' | 'Gold' | 'Silver' | 'Standard';
  avatar: string;
  activeOrder?: {
    orderId: string;
    plan: string;
    country: string;
    status: 'active' | 'pending' | 'expired' | 'issue';
    dataUsed: string;
    totalData: string;
    expiry: string;
    iccid: string;
  };
  pastOrdersCount: number;
  openIssuesCount: number;
  sentiment: 'positive' | 'neutral' | 'frustrated';
}

export interface CustomerQueueItem {
  id: string;
  customerName: string;
  channel: 'Zalo' | 'Website' | 'Facebook' | 'Email';
  lastMessage: string;
  waitTime: string;
  priority: 'high' | 'medium' | 'normal';
  slaStatus: 'ok' | 'warning' | 'breached';
  assignedTo: string;
  unreadCount: number;
  customerData: CustomerData;
}

export interface PolicyDocument {
  id: string;
  title: string;
  category: string;
  version: string;
  lastUpdated: string;
  expiryDate: string;
  owner: string;
  status: 'active' | 'in_review' | 'expiring_soon' | 'archived';
  chunksCount: number;
  retrievalHitCount: number;
  scope: string[];
}

export interface AdminSystemMetrics {
  totalRequestsToday: number;
  avgLatencyMs: number;
  ragAccuracyScore: number;
  tokenCostTodayUsd: number;
  activeUsersNow: number;
  hitlActionsPending: number;
  modelsRouting: {
    name: string;
    provider: string;
    sharePercent: number;
    avgCostPer1k: string;
  }[];
}
