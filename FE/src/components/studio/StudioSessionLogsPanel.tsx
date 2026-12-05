import React from 'react';
import {
  AlertTriangle,
  Bot,
  Globe,
  LoaderCircle,
  MessageSquareText,
  RefreshCw,
  ThumbsDown,
  ThumbsUp,
  UserRound,
} from 'lucide-react';
import {
  blueAiApi,
  type StudioBotSessionDetail,
  type StudioBotSessionSummary,
} from '../../api/blueAiApi';
import { renderPlainTextWithLtrIslands } from '../chat/bidiText';
import { errorMessage } from './StudioPrimitives';

type SessionFilter = 'all' | 'fallback' | 'negative';

export interface StudioSessionLogsPanelProps {
  botId: string;
  botName?: string;
}

function formatDateTime(iso?: string | null): string {
  if (!iso) return '—';
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return iso;
  return date.toLocaleString('vi-VN', {
    day: '2-digit',
    month: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
  });
}

function formatLanguageCode(code?: string | null): string {
  return code && code.trim() ? code.trim() : 'vi';
}

function answerStatusLabel(status?: string | null): string {
  switch (status) {
    case 'SAFE_FALLBACK':
      return 'Safe fallback';
    case 'NEEDS_DETAILS':
      return 'Cần thêm thông tin';
    case 'INSUFFICIENT_EVIDENCE':
      return 'Thiếu căn cứ KB';
    case 'ANSWERED':
      return 'Đã trả lời';
    default:
      return status || '';
  }
}

/** CSKH session log and quality inspection panel for a Studio bot. */
export function StudioSessionLogsPanel({ botId, botName }: StudioSessionLogsPanelProps) {
  const [sessions, setSessions] = React.useState<StudioBotSessionSummary[]>([]);
  const [filter, setFilter] = React.useState<SessionFilter>('all');
  const [selectedSessionId, setSelectedSessionId] = React.useState<string>('');
  const [detail, setDetail] = React.useState<StudioBotSessionDetail | null>(null);
  const [isLoadingList, setIsLoadingList] = React.useState(true);
  const [isLoadingDetail, setIsLoadingDetail] = React.useState(false);
  const [listError, setListError] = React.useState('');
  const [detailError, setDetailError] = React.useState('');
  const [refreshTick, setRefreshTick] = React.useState(0);

  React.useEffect(() => {
    let active = true;
    setIsLoadingList(true);
    setListError('');
    void blueAiApi
      .listBotSessions(botId)
      .then(items => {
        if (!active) return;
        setSessions(items);
        setSelectedSessionId(current => {
          if (current && items.some(item => item.sessionId === current)) return current;
          return items[0]?.sessionId ?? '';
        });
      })
      .catch(err => {
        if (!active) return;
        setSessions([]);
        setSelectedSessionId('');
        setDetail(null);
        setListError(errorMessage(err));
      })
      .finally(() => {
        if (active) setIsLoadingList(false);
      });
    return () => {
      active = false;
    };
  }, [botId, refreshTick]);

  const filteredSessions = React.useMemo(() => {
    if (filter === 'fallback') return sessions.filter(item => item.fallbackCount > 0);
    if (filter === 'negative') return sessions.filter(item => item.negativeFeedbackCount > 0);
    return sessions;
  }, [sessions, filter]);

  React.useEffect(() => {
    if (filteredSessions.length === 0) {
      setSelectedSessionId('');
      setDetail(null);
      return;
    }
    if (!filteredSessions.some(item => item.sessionId === selectedSessionId)) {
      setSelectedSessionId(filteredSessions[0].sessionId);
    }
  }, [filteredSessions, selectedSessionId]);

  React.useEffect(() => {
    if (!selectedSessionId) {
      setDetail(null);
      setDetailError('');
      return;
    }
    let active = true;
    setIsLoadingDetail(true);
    setDetailError('');
    void blueAiApi
      .getBotSessionDetail(botId, selectedSessionId)
      .then(result => {
        if (active) setDetail(result);
      })
      .catch(err => {
        if (active) {
          setDetail(null);
          setDetailError(errorMessage(err));
        }
      })
      .finally(() => {
        if (active) setIsLoadingDetail(false);
      });
    return () => {
      active = false;
    };
  }, [botId, selectedSessionId, refreshTick]);

  const metrics = React.useMemo(() => {
    let totalFallbacks = 0;
    let fallbackSessions = 0;
    let negativeSessions = 0;
    let positiveCount = 0;
    let negativeCount = 0;
    for (const item of sessions) {
      totalFallbacks += item.fallbackCount;
      if (item.fallbackCount > 0) fallbackSessions += 1;
      if (item.negativeFeedbackCount > 0) negativeSessions += 1;
      positiveCount += item.positiveFeedbackCount;
      negativeCount += item.negativeFeedbackCount;
    }
    return {
      totalSessions: sessions.length,
      totalFallbacks,
      fallbackSessions,
      negativeSessions,
      positiveCount,
      negativeCount,
    };
  }, [sessions]);

  const filterButtons: { id: SessionFilter; label: string; count: number }[] = [
    { id: 'all', label: 'Tất cả', count: metrics.totalSessions },
    { id: 'fallback', label: 'Có Fallback', count: metrics.fallbackSessions },
    { id: 'negative', label: 'Đánh giá chưa tốt', count: metrics.negativeSessions },
  ];

  return (
    <div className="mx-auto max-w-7xl space-y-5">
      <div className="flex flex-wrap items-center justify-between gap-3 rounded-2xl border border-slate-200 bg-white px-5 py-4 shadow-sm dark:border-slate-800 dark:bg-[#0B1324]">
        <div>
          <h1 className="text-base font-black text-slate-900 dark:text-white">
            Nhật ký phiên widget &amp; Giám sát CSKH{botName ? ` — ${botName}` : ''}
          </h1>
          <p className="mt-0.5 text-xs text-slate-500">
            Theo dõi hội thoại widget gần đây, phát hiện lượt fallback và rà soát phản hồi 👍 / 👎 của khách hàng.
          </p>
        </div>
        <button
          type="button"
          onClick={() => setRefreshTick(tick => tick + 1)}
          disabled={isLoadingList}
          className="inline-flex items-center gap-2 rounded-xl border border-slate-200 bg-white px-3.5 py-2 text-xs font-bold text-slate-700 hover:border-cobalt-300 hover:text-cobalt-700 disabled:opacity-50 dark:border-slate-700 dark:bg-slate-900 dark:text-slate-200"
        >
          <RefreshCw className={`h-3.5 w-3.5 ${isLoadingList ? 'animate-spin' : ''}`} />
          Làm mới
        </button>
      </div>

      {/* Summary metrics */}
      <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-4">
        <MetricCard
          label="Phiên gần đây"
          value={metrics.totalSessions}
          icon={MessageSquareText}
          tone="cobalt"
        />
        <MetricCard
          label="Lượt Fallback"
          value={metrics.totalFallbacks}
          icon={AlertTriangle}
          tone={metrics.totalFallbacks > 0 ? 'amber' : 'slate'}
        />
        <MetricCard
          label="Đánh giá 👍"
          value={metrics.positiveCount}
          icon={ThumbsUp}
          tone="emerald"
        />
        <MetricCard
          label="Đánh giá 👎"
          value={metrics.negativeCount}
          icon={ThumbsDown}
          tone={metrics.negativeCount > 0 ? 'rose' : 'slate'}
        />
      </div>

      {listError && (
        <div role="alert" className="rounded-xl border border-rose-200 bg-rose-50 px-4 py-3 text-sm text-rose-700 dark:border-rose-900 dark:bg-rose-950/40 dark:text-rose-300">
          {listError}
        </div>
      )}

      {/* Master-detail session explorer */}
      <div className="grid gap-5 lg:grid-cols-[340px_minmax(0,1fr)]">
        <aside className="overflow-hidden rounded-2xl border border-slate-200 bg-white shadow-sm dark:border-slate-800 dark:bg-[#0B1324]">
          <div className="border-b border-slate-200 p-3 dark:border-slate-800">
            <div className="flex flex-wrap gap-1.5" role="group" aria-label="Lọc phiên hội thoại">
              {filterButtons.map(btn => {
                const active = filter === btn.id;
                return (
                  <button
                    key={btn.id}
                    type="button"
                    aria-pressed={active}
                    onClick={() => setFilter(btn.id)}
                    className={`inline-flex items-center gap-1.5 rounded-xl px-2.5 py-1.5 text-xs font-bold transition-colors ${
                      active
                        ? 'bg-cobalt-600 text-white'
                        : 'bg-slate-100 text-slate-600 hover:bg-slate-200 dark:bg-slate-800 dark:text-slate-300 dark:hover:bg-slate-700'
                    }`}
                  >
                    <span>{btn.label}</span>
                    <span className={`rounded-full px-1.5 py-0.5 text-[10px] ${active ? 'bg-white/20 text-white' : 'bg-white text-slate-600 dark:bg-slate-900 dark:text-slate-300'}`}>
                      {btn.count}
                    </span>
                  </button>
                );
              })}
            </div>
          </div>

          <div className="max-h-[60vh] overflow-y-auto p-2">
            {isLoadingList ? (
              <div className="flex items-center justify-center py-12 text-xs text-slate-500">
                <LoaderCircle className="mr-2 h-4 w-4 animate-spin text-cobalt-600" />
                Đang tải danh sách phiên...
              </div>
            ) : filteredSessions.length === 0 ? (
              <p className="px-3 py-10 text-center text-xs text-slate-400">
                {sessions.length === 0
                  ? 'Chưa có phiên hội thoại widget nào.'
                  : 'Không có phiên phù hợp bộ lọc hiện tại.'}
              </p>
            ) : (
              filteredSessions.map(session => {
                const selected = session.sessionId === selectedSessionId;
                const lang = formatLanguageCode(session.replyLanguage);
                return (
                  <button
                    key={session.sessionId}
                    type="button"
                    aria-pressed={selected}
                    onClick={() => setSelectedSessionId(session.sessionId)}
                    className={`mb-1.5 w-full rounded-xl border p-3 text-left transition-colors ${
                      selected
                        ? 'border-cobalt-300 bg-cobalt-50/70 dark:border-cobalt-700 dark:bg-cobalt-950/50'
                        : 'border-transparent hover:bg-slate-50 dark:hover:bg-slate-800/60'
                    }`}
                  >
                    <div className="flex items-center justify-between gap-2">
                      <span className="inline-flex items-center gap-1 rounded-full bg-slate-100 px-2 py-0.5 font-mono text-[10px] font-bold text-slate-700 dark:bg-slate-800 dark:text-slate-200">
                        <Globe className="h-2.5 w-2.5 text-cobalt-500" />
                        {lang}
                      </span>
                      <span className="text-[11px] text-slate-400">{formatDateTime(session.updatedAt)}</span>
                    </div>
                    <p dir="auto" className="bidi-plaintext mt-1.5 line-clamp-2 text-xs font-bold text-slate-800 dark:text-slate-100">
                      {session.lastUserMessage || 'Phiên mới (chưa có câu hỏi)'}
                    </p>
                    <div className="mt-2 flex flex-wrap items-center gap-1.5 text-[10px] font-bold">
                      <span className="rounded-md bg-slate-100 px-1.5 py-0.5 text-slate-600 dark:bg-slate-800 dark:text-slate-300">
                        {session.turnCount} lượt
                      </span>
                      {session.fallbackCount > 0 && (
                        <span className="rounded-md bg-amber-100 px-1.5 py-0.5 text-amber-800 dark:bg-amber-950 dark:text-amber-300">
                          {session.fallbackCount} fallback
                        </span>
                      )}
                      {session.positiveFeedbackCount > 0 && (
                        <span className="rounded-md bg-emerald-100 px-1.5 py-0.5 text-emerald-700 dark:bg-emerald-950 dark:text-emerald-300">
                          👍 {session.positiveFeedbackCount}
                        </span>
                      )}
                      {session.negativeFeedbackCount > 0 && (
                        <span className="rounded-md bg-rose-100 px-1.5 py-0.5 text-rose-700 dark:bg-rose-950 dark:text-rose-300">
                          👎 {session.negativeFeedbackCount}
                        </span>
                      )}
                    </div>
                  </button>
                );
              })
            )}
          </div>
        </aside>

        <main className="min-w-0 rounded-2xl border border-slate-200 bg-white p-5 shadow-sm dark:border-slate-800 dark:bg-[#0B1324] sm:p-6">
          {!selectedSessionId ? (
            <div className="flex min-h-72 flex-col items-center justify-center text-center text-slate-400">
              <MessageSquareText className="h-9 w-9 text-slate-300 dark:text-slate-600" />
              <p className="mt-3 text-sm font-bold text-slate-500">Chọn một phiên ở danh sách bên trái để kiểm tra chi tiết.</p>
            </div>
          ) : isLoadingDetail ? (
            <div className="flex min-h-72 items-center justify-center text-xs text-slate-500">
              <LoaderCircle className="mr-2 h-5 w-5 animate-spin text-cobalt-600" />
              Đang tải nội dung phiên...
            </div>
          ) : detailError ? (
            <div role="alert" className="rounded-xl border border-rose-200 bg-rose-50 px-4 py-3 text-sm text-rose-700 dark:border-rose-900 dark:bg-rose-950/40 dark:text-rose-300">
              {detailError}
            </div>
          ) : detail ? (
            <div className="space-y-4">
              <header className="flex flex-wrap items-start justify-between gap-3 border-b border-slate-200 pb-4 dark:border-slate-800">
                <div>
                  <div className="flex flex-wrap items-center gap-2">
                    <h2 className="text-sm font-black text-slate-900 dark:text-white">
                      Chi tiết phiên #{detail.sessionId.slice(0, 8)}
                    </h2>
                    <span className="inline-flex items-center gap-1 rounded-full bg-cobalt-50 px-2.5 py-0.5 font-mono text-[11px] font-bold text-cobalt-700 dark:bg-cobalt-950 dark:text-cobalt-300">
                      <Globe className="h-3 w-3" />
                      {formatLanguageCode(detail.replyLanguage)}
                    </span>
                    {detail.fallbackCount > 0 && (
                      <span className="rounded-full bg-amber-100 px-2.5 py-0.5 text-[11px] font-bold text-amber-800 dark:bg-amber-950 dark:text-amber-300">
                        {detail.fallbackCount} fallback
                      </span>
                    )}
                  </div>
                  <p className="mt-1 text-xs text-slate-500">
                    Release <code className="font-mono">{detail.releaseId}</code> • Tạo lúc {formatDateTime(detail.createdAt)} • Cập nhật {formatDateTime(detail.updatedAt)}
                  </p>
                </div>
                <div className="flex items-center gap-2 text-xs font-bold">
                  <span className="rounded-lg bg-emerald-50 px-2.5 py-1 text-emerald-700 dark:bg-emerald-950/50 dark:text-emerald-300">
                    👍 {detail.positiveFeedbackCount}
                  </span>
                  <span className="rounded-lg bg-rose-50 px-2.5 py-1 text-rose-700 dark:bg-rose-950/50 dark:text-rose-300">
                    👎 {detail.negativeFeedbackCount}
                  </span>
                </div>
              </header>

              {detail.turns.length === 0 ? (
                <p className="py-8 text-center text-xs text-slate-400">Phiên này chưa ghi nhận lượt hỏi đáp nào.</p>
              ) : (
                <div className="space-y-4">
                  {detail.turns.map((turn, index) => (
                    <article
                      key={turn.requestId || `turn-${index}`}
                      className="space-y-2.5 rounded-2xl border border-slate-200/80 bg-slate-50/60 p-4 dark:border-slate-800 dark:bg-slate-900/40"
                    >
                      <div className="flex flex-wrap items-center justify-between gap-2 text-[11px] text-slate-500">
                        <span className="font-bold">Lượt #{index + 1} • {formatDateTime(turn.createdAt)}</span>
                        <div className="flex flex-wrap items-center gap-1.5">
                          {turn.answerStatus && (
                            <span className="rounded-full bg-slate-200/80 px-2 py-0.5 font-semibold text-slate-700 dark:bg-slate-800 dark:text-slate-300">
                              {answerStatusLabel(turn.answerStatus)}
                            </span>
                          )}
                          {turn.fallback && (
                            <span className="rounded-full bg-amber-100 px-2 py-0.5 font-bold text-amber-800 dark:bg-amber-950 dark:text-amber-300">
                              Fallback
                            </span>
                          )}
                          {turn.feedback === 'up' && (
                            <span className="rounded-full bg-emerald-100 px-2 py-0.5 font-bold text-emerald-700 dark:bg-emerald-950 dark:text-emerald-300">
                              👍 Hữu ích
                            </span>
                          )}
                          {turn.feedback === 'down' && (
                            <span className="rounded-full bg-rose-100 px-2 py-0.5 font-bold text-rose-700 dark:bg-rose-950 dark:text-rose-300">
                              👎 Chưa tốt
                            </span>
                          )}
                        </div>
                      </div>

                      <div className="flex items-start gap-2.5">
                        <div className="mt-0.5 flex h-7 w-7 shrink-0 items-center justify-center rounded-full bg-slate-200 text-slate-600 dark:bg-slate-700 dark:text-slate-200">
                          <UserRound className="h-3.5 w-3.5" />
                        </div>
                        <div
                          dir="auto"
                          className="bidi-plaintext flex-1 rounded-xl bg-cobalt-600 px-3.5 py-2.5 text-sm leading-relaxed text-white whitespace-pre-wrap [overflow-wrap:anywhere]"
                        >
                          {renderPlainTextWithLtrIslands(turn.userMessage)}
                        </div>
                      </div>

                      <div className="flex items-start gap-2.5">
                        <div className="mt-0.5 flex h-7 w-7 shrink-0 items-center justify-center rounded-xl bg-cobalt-50 text-cobalt-600 dark:bg-cobalt-950 dark:text-cobalt-300">
                          <Bot className="h-3.5 w-3.5" />
                        </div>
                        <div
                          dir="auto"
                          className="bidi-plaintext flex-1 rounded-xl border border-slate-200 bg-white px-3.5 py-2.5 text-sm leading-relaxed text-slate-800 whitespace-pre-wrap [overflow-wrap:anywhere] dark:border-slate-700 dark:bg-slate-950 dark:text-slate-200"
                        >
                          {renderPlainTextWithLtrIslands(turn.assistantMessage)}
                        </div>
                      </div>
                    </article>
                  ))}
                </div>
              )}
            </div>
          ) : null}
        </main>
      </div>
    </div>
  );
}

function MetricCard({
  label,
  value,
  icon: Icon,
  tone,
}: {
  label: string;
  value: number;
  icon: React.ComponentType<{ className?: string }>;
  tone: 'cobalt' | 'amber' | 'emerald' | 'rose' | 'slate';
}) {
  const toneClasses = {
    cobalt: 'bg-cobalt-50 text-cobalt-600 dark:bg-cobalt-950 dark:text-cobalt-300',
    amber: 'bg-amber-50 text-amber-600 dark:bg-amber-950 dark:text-amber-300',
    emerald: 'bg-emerald-50 text-emerald-600 dark:bg-emerald-950 dark:text-emerald-300',
    rose: 'bg-rose-50 text-rose-600 dark:bg-rose-950 dark:text-rose-300',
    slate: 'bg-slate-100 text-slate-500 dark:bg-slate-800 dark:text-slate-300',
  }[tone];

  return (
    <div className="flex items-center justify-between rounded-2xl border border-slate-200 bg-white p-4 shadow-sm dark:border-slate-800 dark:bg-[#0B1324]">
      <div>
        <p className="text-[11px] font-bold uppercase tracking-wider text-slate-400">{label}</p>
        <p className="mt-1 text-2xl font-black text-slate-900 dark:text-white">{value}</p>
      </div>
      <div className={`flex h-10 w-10 items-center justify-center rounded-xl ${toneClasses}`}>
        <Icon className="h-5 w-5" />
      </div>
    </div>
  );
}
