import React, { useEffect, useId, useState } from 'react';
import {
  Bot,
  Building2,
  Calendar,
  Check,
  Edit3,
  ExternalLink,
  Globe,
  Hash,
  Mail,
  MessageSquare,
  Phone,
  ShieldCheck,
  Sparkles,
  Tag,
  Trash2,
  X,
} from 'lucide-react';
import {
  CUSTOMER_LEAD_STATUSES,
  LEAD_STATUS_META,
  SOURCE_CHANNEL_META,
  customAttributesToEntries,
  isSafeHttpUrl,
  type CustomerDetailView,
  type CustomerLeadStatus,
  type CustomerPiiAuditLogView,
  type CustomerView,
} from '../../models/customer/customerTypes';
import { Badge } from '../ui/Badge';
import { Button } from '../ui/Button';

export interface CustomerDetailDrawerProps {
  detail: CustomerDetailView | null;
  piiAuditLogs?: CustomerPiiAuditLogView[];
  loading: boolean;
  loadingPiiAudit?: boolean;
  saving?: boolean;
  deleting?: boolean;
  purging?: boolean;
  onClose: () => void;
  onEdit: (customer: CustomerView) => void;
  onChangeStatus: (customerId: string, status: CustomerLeadStatus) => Promise<unknown> | void;
  onDelete: (customerId: string) => Promise<boolean> | void;
  onPurge?: (customerId: string) => Promise<boolean> | void;
}

function formatDateTime(value?: string | null): string {
  if (!value) return '—';
  const parsed = new Date(value);
  return Number.isNaN(parsed.getTime()) ? value : parsed.toLocaleString('vi-VN');
}

export const CustomerDetailDrawer: React.FC<CustomerDetailDrawerProps> = ({
  detail,
  piiAuditLogs = [],
  loading,
  loadingPiiAudit = false,
  saving = false,
  deleting = false,
  purging = false,
  onClose,
  onEdit,
  onChangeStatus,
  onDelete,
  onPurge,
}) => {
  const titleId = useId();
  const [confirmingDelete, setConfirmingDelete] = useState(false);
  const [confirmingPurge, setConfirmingPurge] = useState(false);

  useEffect(() => {
    setConfirmingDelete(false);
    setConfirmingPurge(false);
  }, [detail?.customer.id]);

  useEffect(() => {
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key === 'Escape' && !deleting) onClose();
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [deleting, onClose]);

  const customer = detail?.customer;
  const interactions = detail?.interactions ?? [];
  const customAttrs = customAttributesToEntries(customer?.customAttributes);
  const statusMeta = customer ? (LEAD_STATUS_META[customer.leadStatus] ?? LEAD_STATUS_META.NEW) : LEAD_STATUS_META.NEW;
  const channelMeta = customer
    ? (SOURCE_CHANNEL_META[customer.sourceChannel] ?? SOURCE_CHANNEL_META.MANUAL)
    : SOURCE_CHANNEL_META.MANUAL;

  return (
    <div
      className="fixed inset-0 z-40 flex justify-end bg-slate-950/45 backdrop-blur-[1px]"
      role="dialog"
      aria-modal="true"
      aria-labelledby={titleId}
      onClick={event => {
        if (event.target === event.currentTarget && !deleting) onClose();
      }}
    >
      <aside className="flex h-full w-full max-w-2xl flex-col border-l border-slate-200 bg-white shadow-2xl dark:border-slate-800 dark:bg-[#0B1528]">
        {/* Header */}
        <div className="flex items-start justify-between gap-4 border-b border-slate-200/80 px-6 py-4 dark:border-slate-800">
          <div className="flex items-center gap-3 min-w-0">
            <div className="flex h-11 w-11 shrink-0 items-center justify-center rounded-2xl bg-gradient-to-tr from-cobalt-600 to-cyan-500 text-base font-bold text-white shadow-sm">
              {(customer?.fullName || customer?.email || 'K').charAt(0).toUpperCase()}
            </div>
            <div className="min-w-0">
              <h2 id={titleId} className="truncate text-lg font-bold text-slate-900 dark:text-slate-100">
                {loading && !customer
                  ? 'Đang tải hồ sơ 360°...'
                  : customer?.fullName || customer?.email || customer?.phone || 'Khách hàng chưa định danh'}
              </h2>
              {customer && (
                <div className="mt-1 flex flex-wrap items-center gap-1.5">
                  <Badge variant={statusMeta.badgeVariant} size="sm">
                    {statusMeta.label}
                  </Badge>
                  <Badge variant={channelMeta.badgeVariant} size="sm">
                    {channelMeta.label} ({customer.sourceChannel})
                  </Badge>
                  <Badge variant={customer.consentGiven ? 'confirmed' : 'outline'} size="sm">
                    {customer.consentGiven ? 'Đã đồng ý PDPA' : 'Chưa xác nhận PDPA'}
                  </Badge>
                  {customer.externalId && (
                    <Badge variant="subtle" size="sm" className="font-mono">
                      ID: {customer.externalId}
                    </Badge>
                  )}
                </div>
              )}
            </div>
          </div>

          <button
            type="button"
            onClick={onClose}
            aria-label="Đóng hồ sơ 360°"
            className="rounded-xl p-2 text-slate-400 hover:bg-slate-100 hover:text-slate-700 dark:hover:bg-slate-800 dark:hover:text-slate-200"
          >
            <X className="h-5 w-5" />
          </button>
        </div>

        {/* Action Toolbar */}
        {customer && (
          <div className="flex flex-wrap items-center justify-between gap-3 border-b border-slate-100 bg-slate-50/80 px-6 py-3 dark:border-slate-800/80 dark:bg-slate-900/50">
            <label className="flex items-center gap-2 text-xs font-semibold text-slate-600 dark:text-slate-300">
              <span>Trạng thái Lead:</span>
              <select
                aria-label="Cập nhật trạng thái Lead"
                disabled={saving}
                value={customer.leadStatus}
                onChange={e => void onChangeStatus(customer.id, e.target.value as CustomerLeadStatus)}
                className="rounded-lg border border-slate-200 bg-white px-2.5 py-1.5 text-xs font-semibold text-slate-800 dark:border-slate-700 dark:bg-slate-900 dark:text-slate-100"
              >
                {CUSTOMER_LEAD_STATUSES.map(status => (
                  <option key={status} value={status}>
                    {status} — {LEAD_STATUS_META[status].label}
                  </option>
                ))}
              </select>
            </label>

            <div className="flex items-center gap-2">
              <Button variant="outline" size="sm" onClick={() => onEdit(customer)}>
                <Edit3 className="h-3.5 w-3.5" />
                Chỉnh sửa
              </Button>

              {confirmingDelete ? (
                <div className="flex items-center gap-1.5 rounded-xl border border-rose-200 bg-rose-50 px-2 py-1 dark:border-rose-800 dark:bg-rose-950/50">
                  <span className="text-[11px] font-semibold text-rose-700 dark:text-rose-300">Xác nhận xóa?</span>
                  <Button
                    variant="danger"
                    size="sm"
                    loading={deleting}
                    onClick={() => void onDelete(customer.id)}
                    className="h-7 px-2.5 text-[11px]"
                  >
                    <Check className="h-3 w-3" />
                    Xóa vĩnh viễn
                  </Button>
                  <button
                    type="button"
                    onClick={() => setConfirmingDelete(false)}
                    className="rounded-md px-1.5 py-0.5 text-[11px] font-medium text-slate-600 hover:bg-white dark:text-slate-300 dark:hover:bg-slate-800"
                  >
                    Hủy
                  </button>
                </div>
              ) : (
                <Button variant="outline" size="sm" onClick={() => setConfirmingDelete(true)} className="text-rose-600 hover:border-rose-300 hover:bg-rose-50 dark:text-rose-400">
                  <Trash2 className="h-3.5 w-3.5" />
                  Xóa
                </Button>
              )}

              {onPurge && (
                confirmingPurge ? (
                  <div className="flex items-center gap-1.5 rounded-xl border border-rose-300 bg-rose-100/80 px-2 py-1 dark:border-rose-700 dark:bg-rose-950/70">
                    <span className="text-[11px] font-semibold text-rose-800 dark:text-rose-200">GDPR Purge?</span>
                    <Button
                      variant="danger"
                      size="sm"
                      loading={purging}
                      onClick={() => void onPurge(customer.id)}
                      className="h-7 px-2.5 text-[11px]"
                    >
                      <Check className="h-3 w-3" />
                      Xác nhận xóa PII
                    </Button>
                    <button
                      type="button"
                      onClick={() => setConfirmingPurge(false)}
                      className="rounded-md px-1.5 py-0.5 text-[11px] font-medium text-slate-600 hover:bg-white dark:text-slate-300 dark:hover:bg-slate-800"
                    >
                      Hủy
                    </button>
                  </div>
                ) : (
                  <Button
                    variant="outline"
                    size="sm"
                    onClick={() => setConfirmingPurge(true)}
                    className="text-rose-700 hover:border-rose-400 hover:bg-rose-50 dark:text-rose-300"
                  >
                    <ShieldCheck className="h-3.5 w-3.5" />
                    Xóa dữ liệu (GDPR Purge)
                  </Button>
                )
              )}
            </div>
          </div>
        )}

        {/* Body */}
        <div className="flex-1 overflow-y-auto px-6 py-5 space-y-6">
          {loading && !customer ? (
            <div className="space-y-4">
              <div className="h-24 animate-pulse rounded-2xl bg-slate-100 dark:bg-slate-800/70" />
              <div className="h-32 animate-pulse rounded-2xl bg-slate-100 dark:bg-slate-800/70" />
              <div className="h-40 animate-pulse rounded-2xl bg-slate-100 dark:bg-slate-800/70" />
            </div>
          ) : customer ? (
            <>
              {/* 1. Identity & Contact 360 */}
              <section className="rounded-2xl border border-slate-200/80 bg-slate-50/50 p-4 dark:border-slate-800 dark:bg-slate-900/40">
                <h3 className="mb-3 text-xs font-bold uppercase tracking-wider text-slate-500 dark:text-slate-400">
                  Thông tin Định danh & Liên hệ 360°
                </h3>
                <dl className="grid gap-3 sm:grid-cols-2 text-xs">
                  <div className="flex items-start gap-2">
                    <Mail className="mt-0.5 h-3.5 w-3.5 shrink-0 text-cobalt-600" />
                    <div className="min-w-0">
                      <dt className="text-slate-400">Email</dt>
                      <dd className="truncate font-semibold text-slate-800 dark:text-slate-100">{customer.email || '—'}</dd>
                    </div>
                  </div>

                  <div className="flex items-start gap-2">
                    <Phone className="mt-0.5 h-3.5 w-3.5 shrink-0 text-cobalt-600" />
                    <div className="min-w-0">
                      <dt className="text-slate-400">Số điện thoại</dt>
                      <dd className="truncate font-semibold text-slate-800 dark:text-slate-100">{customer.phone || '—'}</dd>
                    </div>
                  </div>

                  <div className="flex items-start gap-2">
                    <Building2 className="mt-0.5 h-3.5 w-3.5 shrink-0 text-cobalt-600" />
                    <div className="min-w-0">
                      <dt className="text-slate-400">Công ty & Quốc gia</dt>
                      <dd className="font-semibold text-slate-800 dark:text-slate-100">
                        {[customer.company, customer.country].filter(Boolean).join(' • ') || '—'}
                      </dd>
                    </div>
                  </div>

                  <div className="flex items-start gap-2">
                    <Hash className="mt-0.5 h-3.5 w-3.5 shrink-0 text-cobalt-600" />
                    <div className="min-w-0">
                      <dt className="text-slate-400">External ID / Hệ thống ngoài</dt>
                      <dd className="truncate font-mono font-semibold text-slate-800 dark:text-slate-100">
                        {customer.externalId || '—'}
                      </dd>
                    </div>
                  </div>

                  <div className="flex items-start gap-2 sm:col-span-2">
                    <Globe className="mt-0.5 h-3.5 w-3.5 shrink-0 text-cobalt-600" />
                    <div className="min-w-0 flex-1">
                      <dt className="text-slate-400">Trang nguồn thu thập (sourceUrl)</dt>
                      <dd className="truncate font-medium text-slate-800 dark:text-slate-200">
                        {customer.sourceUrl ? (
                          isSafeHttpUrl(customer.sourceUrl) ? (
                            <a
                              href={customer.sourceUrl}
                              target="_blank"
                              rel="noopener noreferrer"
                              className="inline-flex items-center gap-1 text-cobalt-600 hover:underline dark:text-cobalt-400"
                            >
                              <span className="truncate">{customer.sourceUrl}</span>
                              <ExternalLink className="h-3 w-3 shrink-0" />
                            </a>
                          ) : (
                            <span>{customer.sourceUrl}</span>
                          )
                        ) : (
                          '—'
                        )}
                      </dd>
                    </div>
                  </div>

                  <div className="flex items-start gap-2">
                    <Bot className="mt-0.5 h-3.5 w-3.5 shrink-0 text-cobalt-600" />
                    <div className="min-w-0">
                      <dt className="text-slate-400">Bot & Phiên nguồn</dt>
                      <dd className="truncate font-mono text-slate-700 dark:text-slate-300">
                        {[customer.sourceBotId && `Bot: ${customer.sourceBotId}`, customer.sourceSessionId && `Session: ${customer.sourceSessionId}`]
                          .filter(Boolean)
                          .join(' • ') || '—'}
                      </dd>
                    </div>
                  </div>

                  <div className="flex items-start gap-2">
                    <Calendar className="mt-0.5 h-3.5 w-3.5 shrink-0 text-cobalt-600" />
                    <div className="min-w-0">
                      <dt className="text-slate-400">Tạo lúc / Tương tác cuối</dt>
                      <dd className="text-slate-700 dark:text-slate-300">
                        {formatDateTime(customer.createdAt)} • {formatDateTime(customer.lastInteractionAt)}
                      </dd>
                    </div>
                  </div>
                </dl>
              </section>

              {/* 1b. PDPA / Nghị định 13 / GDPR Compliance & Retention */}
              <section className="rounded-2xl border border-emerald-200/80 bg-emerald-50/40 p-4 dark:border-emerald-900/50 dark:bg-emerald-950/20">
                <h3 className="mb-3 flex items-center gap-1.5 text-xs font-bold uppercase tracking-wider text-emerald-800 dark:text-emerald-300">
                  <ShieldCheck className="h-3.5 w-3.5" />
                  Tuân thủ PDPA / Nghị định 13 & GDPR
                </h3>
                <dl className="grid gap-3 sm:grid-cols-2 text-xs">
                  <div>
                    <dt className="text-slate-400">Trạng thái đồng ý (Consent)</dt>
                    <dd className="mt-0.5 font-semibold text-slate-800 dark:text-slate-100">
                      {customer.consentGiven ? 'Đã xác nhận đồng ý' : 'Chưa xác nhận'}
                      {customer.consentSource ? ` (${customer.consentSource})` : ''}
                    </dd>
                  </div>
                  <div>
                    <dt className="text-slate-400">Thời điểm đồng ý / Hạn lưu trữ</dt>
                    <dd className="mt-0.5 text-slate-700 dark:text-slate-300">
                      {formatDateTime(customer.consentAt)} • Hết hạn: {formatDateTime(customer.retentionExpiresAt)}
                    </dd>
                  </div>
                </dl>
              </section>

              {/* 2. Interests, Tags, Custom Attributes & Notes */}
              <section className="space-y-3 rounded-2xl border border-slate-200/80 p-4 dark:border-slate-800">
                <h3 className="text-xs font-bold uppercase tracking-wider text-slate-500 dark:text-slate-400">
                  Nhu cầu, Phân loại & Thuộc tính mở rộng
                </h3>

                <div>
                  <p className="text-[11px] font-semibold text-slate-400">Tóm tắt nhu cầu (interestsSummary)</p>
                  <p className="mt-0.5 text-sm text-slate-800 dark:text-slate-100">
                    {customer.interestsSummary || customer.lastMessagePreview || 'Chưa có tóm tắt nhu cầu.'}
                  </p>
                </div>

                {customer.tags.length > 0 && (
                  <div>
                    <p className="mb-1.5 flex items-center gap-1 text-[11px] font-semibold text-slate-400">
                      <Tag className="h-3 w-3" />
                      Nhãn (Tags)
                    </p>
                    <div className="flex flex-wrap gap-1.5">
                      {customer.tags.map(tag => (
                        <Badge key={tag} variant="default" size="sm">
                          #{tag}
                        </Badge>
                      ))}
                    </div>
                  </div>
                )}

                <div>
                  <p className="mb-1.5 text-[11px] font-semibold text-slate-400">
                    Thuộc tính mở rộng (customAttributes)
                  </p>
                  {customAttrs.length > 0 ? (
                    <div className="grid gap-2 sm:grid-cols-2">
                      {customAttrs.map(attr => (
                        <div
                          key={attr.key}
                          className="flex items-center justify-between gap-2 rounded-xl border border-slate-200/70 bg-slate-50 px-3 py-2 text-xs dark:border-slate-800 dark:bg-slate-900/60"
                        >
                          <span className="font-mono text-slate-500 dark:text-slate-400">{attr.key}</span>
                          <span className="truncate font-semibold text-slate-800 dark:text-slate-100">{attr.value}</span>
                        </div>
                      ))}
                    </div>
                  ) : (
                    <p className="text-xs text-slate-400">Không có thuộc tính mở rộng.</p>
                  )}
                </div>

                {customer.notes && (
                  <div className="rounded-xl bg-amber-50/70 p-3 text-xs text-amber-950 border border-amber-200/70 dark:bg-amber-950/30 dark:text-amber-200 dark:border-amber-800/60">
                    <p className="font-bold mb-0.5">Ghi chú nội bộ</p>
                    <p className="whitespace-pre-wrap leading-relaxed">{customer.notes}</p>
                  </div>
                )}
              </section>

              {/* 3. Chronological Interactions & Extracted Fields */}
              <section className="space-y-3">
                <div className="flex items-center justify-between">
                  <h3 className="flex items-center gap-1.5 text-xs font-bold uppercase tracking-wider text-slate-500 dark:text-slate-400">
                    <MessageSquare className="h-3.5 w-3.5 text-cobalt-600" />
                    Lịch sử tin nhắn & dữ liệu trích xuất ({interactions.length || customer.messageCount})
                  </h3>
                </div>

                {interactions.length === 0 ? (
                  <div className="rounded-2xl border border-dashed border-slate-200 p-6 text-center text-xs text-slate-500 dark:border-slate-800">
                    Chưa có lịch sử tin nhắn chi tiết cho hồ sơ này.
                  </div>
                ) : (
                  <div className="space-y-3">
                    {interactions.map(interaction => {
                      const extractedEntries = Object.entries(interaction.extractedFields || {});
                      const isUser = interaction.role.toLowerCase() === 'user' || interaction.role.toLowerCase() === 'customer';
                      return (
                        <div
                          key={interaction.id}
                          className={`rounded-2xl border p-3.5 text-xs ${
                            isUser
                              ? 'border-cobalt-200/80 bg-cobalt-50/40 dark:border-cobalt-900/70 dark:bg-cobalt-950/25'
                              : 'border-slate-200/80 bg-white dark:border-slate-800 dark:bg-slate-900/50'
                          }`}
                        >
                          <div className="mb-1.5 flex flex-wrap items-center justify-between gap-2">
                            <div className="flex items-center gap-1.5">
                              <Badge variant={isUser ? 'default' : 'subtle'} size="sm">
                                {isUser ? 'Khách hàng' : interaction.role}
                              </Badge>
                              <Badge variant="outline" size="sm">
                                {interaction.channel}
                              </Badge>
                              {interaction.sessionId && (
                                <span className="font-mono text-[10.5px] text-slate-400">
                                  #{interaction.sessionId}
                                </span>
                              )}
                            </div>
                            <span className="text-[11px] text-slate-400">
                              {formatDateTime(interaction.createdAt)}
                            </span>
                          </div>

                          <p className="whitespace-pre-wrap text-sm leading-relaxed text-slate-800 dark:text-slate-100">
                            {interaction.content}
                          </p>

                          {extractedEntries.length > 0 && (
                            <div className="mt-2.5 flex flex-wrap items-center gap-1.5 border-t border-slate-200/60 pt-2 dark:border-slate-800">
                              <span className="inline-flex items-center gap-1 text-[11px] font-semibold text-emerald-700 dark:text-emerald-400">
                                <Sparkles className="h-3 w-3" />
                                Đã trích xuất:
                              </span>
                              {extractedEntries.map(([field, val]) => (
                                <Badge key={field} variant="confirmed" size="sm" className="font-mono">
                                  {field}: {val}
                                </Badge>
                              ))}
                            </div>
                          )}
                        </div>
                      );
                    })}
                  </div>
                )}
              </section>

              {/* 4. PII Access & Erasure Audit Trail */}
              <section className="space-y-3 rounded-2xl border border-slate-200/80 p-4 dark:border-slate-800">
                <h3 className="flex items-center gap-1.5 text-xs font-bold uppercase tracking-wider text-slate-500 dark:text-slate-400">
                  <ShieldCheck className="h-3.5 w-3.5 text-cobalt-600" />
                  Nhật ký truy cập & xử lý PII ({piiAuditLogs.length})
                </h3>
                {loadingPiiAudit && piiAuditLogs.length === 0 ? (
                  <p className="text-xs text-slate-400">Đang tải nhật ký kiểm toán PII...</p>
                ) : piiAuditLogs.length === 0 ? (
                  <p className="text-xs text-slate-400">Chưa có bản ghi kiểm toán PII nào cho hồ sơ này.</p>
                ) : (
                  <div className="space-y-2">
                    {piiAuditLogs.slice(0, 10).map(entry => (
                      <div
                        key={entry.id}
                        className="flex flex-wrap items-center justify-between gap-2 rounded-xl border border-slate-200/70 bg-slate-50/70 px-3 py-2 text-xs dark:border-slate-800 dark:bg-slate-900/50"
                      >
                        <div className="min-w-0">
                          <span className="font-mono font-bold text-slate-800 dark:text-slate-100">
                            {entry.action}
                          </span>
                          <span className="ml-2 text-slate-500">({entry.channel})</span>
                          {entry.detail && (
                            <p className="mt-0.5 truncate text-[11px] text-slate-500 dark:text-slate-400">
                              {entry.detail}
                            </p>
                          )}
                        </div>
                        <span className="text-[11px] text-slate-400">
                          {formatDateTime(entry.createdAt)}
                        </span>
                      </div>
                    ))}
                  </div>
                )}
              </section>
            </>
          ) : (
            <p className="py-10 text-center text-sm text-slate-500">Không tìm thấy hồ sơ khách hàng.</p>
          )}
        </div>
      </aside>
    </div>
  );
};
