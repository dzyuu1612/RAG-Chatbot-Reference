import type {
  ConversationContextSourceResponse,
  ConversationMessageResponse,
  RagSourceResponse,
} from './apiTypes';

export type StudioBotStatus = 'DRAFT' | 'PUBLISHED' | 'ARCHIVED';
export type StudioDialogNodeType = 'WELCOME' | 'ROUTE' | 'FALLBACK' | 'FOLDER';
export type StudioDialogNextStep = 'WAIT_FOR_REPLY' | 'SKIP_USER_INPUT' | 'JUMP_TO';

export interface StudioBotSummary {
  id: string;
  name: string;
  description: string;
  locale: string;
  timezone: string;
  blueAiCoreEnabled?: boolean;
  dialogEnabled?: boolean;
  widgetDocumentIds?: string[];
  customInstructions?: string;
  status: StudioBotStatus;
  publicKey: string;
  draftRevision: number;
  publishedReleaseId?: string;
  updatedAt: string;
  active?: boolean;
  customization?: StudioCustomization;
}

export interface StudioCustomization {
  identityRole?: string;
  tonePreset?: string;
  answerLength?: string;
  responseStructure?: string;
  proactivity?: string;
  citationPolicy?: string;
  noSourcePolicy?: string;
  preferredTerms?: string;
  forbiddenTerms?: string;
  fallbackMessage?: string;
  escalationMessage?: string;
  responseProfile?: string;
}

export interface StudioApiKeySettings {
  requestsPerMinute: number;
  defaultRequestsPerMinute: number;
  published: boolean;
  apiKey?: string;
  publishedRequestsPerMinute?: number;
  releaseId?: string;
}

export interface StudioIntent {
  name: string;
  description: string;
  examples: string[];
}

export interface StudioEntityValue {
  value: string;
  synonyms: string[];
}

export interface StudioEntity {
  name: string;
  description: string;
  values: StudioEntityValue[];
}

export interface StudioDialogReply {
  responseText?: string | null;
  missingEntityPrompt?: string | null;
  irrelevantResponseText?: string | null;
}

export interface StudioDialogNode {
  translations?: Record<string, StudioDialogReply> | null;
  englishResponseText?: string;
  englishMissingEntityPrompt?: string;
  englishIrrelevantResponseText?: string;
  name: string;
  type: StudioDialogNodeType;
  parentNode?: string;
  matchIntent: string;
  matchEntityName: string;
  matchEntityValue: string;
  requiredEntityName: string;
  responseText: string;
  missingEntityPrompt: string;
  nextStep?: StudioDialogNextStep;
  jumpToNode?: string;
  irrelevantResponseText?: string;
  priority: number;
  contextReusePolicy?: 'NONE' | 'CONFIRMED_ONLY';
}

export interface StudioBotConfiguration {
  bot: StudioBotSummary;
  intents: StudioIntent[];
  entities: StudioEntity[];
  dialogNodes: StudioDialogNode[];
  customization?: StudioCustomization;
}

export interface StudioPreviewContext {
  pendingIntent?: string;
  pendingEntity?: string;
  lastIntent?: string;
  variables: Record<string, string>;
  waitingNode?: string;
  suggestedVariables?: Record<string, string>;
  suggestionSource?: string;
}

export interface StudioDialogTrace {
  route: string;
  reason: string;
  visitedNodes: string[];
  confirmedEntities: Record<string, string>;
  contextSource?: string;
}

export interface StudioPreviewHistoryMessage {
  role: 'user' | 'assistant';
  content: string;
}

export interface StudioRuntimeResponse {
  message: string;
  answerStatus?: ConversationMessageResponse['answerStatus'];
  matchedIntent?: string;
  recognizedEntities: Record<string, string>;
  matchedNode?: string;
  context: StudioPreviewContext;
  fallback: boolean;
  dialogHandled?: boolean;
  trace?: StudioDialogTrace;
  sources?: RagSourceResponse[];
  contextSources?: ConversationContextSourceResponse[];
}

export interface StudioPublishResponse {
  releaseId: string;
  revision: number;
  publicKey: string;
  publishedAt: string;
}

export interface StudioBotSessionSummary {
  sessionId: string;
  releaseId: string;
  replyLanguage?: string | null;
  turnCount: number;
  fallbackCount: number;
  positiveFeedbackCount: number;
  negativeFeedbackCount: number;
  lastUserMessage?: string | null;
  createdAt: string;
  updatedAt: string;
  expiresAt: string;
}

export interface StudioBotSessionTurn {
  requestId: string;
  userMessage: string;
  assistantMessage: string;
  fallback: boolean;
  answerStatus?: ConversationMessageResponse['answerStatus'];
  feedback?: 'up' | 'down' | null;
  createdAt: string;
}

export interface StudioBotSessionDetail {
  sessionId: string;
  releaseId: string;
  replyLanguage?: string | null;
  turnCount: number;
  fallbackCount: number;
  positiveFeedbackCount: number;
  negativeFeedbackCount: number;
  createdAt: string;
  updatedAt: string;
  expiresAt: string;
  turns: StudioBotSessionTurn[];
}
