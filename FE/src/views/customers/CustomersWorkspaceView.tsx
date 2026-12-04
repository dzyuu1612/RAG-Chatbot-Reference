import React, { useState } from 'react';
import {
  ChevronLeft,
  ChevronRight,
  Code2,
  Globe2,
  MessageSquare,
  Plus,
  RefreshCw,
  RotateCcw,
  Search,
  Sparkles,
  Users,
} from 'lucide-react';
import { useCustomerController } from '../../controllers/customer/useCustomerController';
import type { CustomerApi } from '../../models/customer/customerApi';
import {
  CUSTOMER_LEAD_STATUSES,
  CUSTOMER_SOURCE_CHANNELS,
  LEAD_STATUS_META,
  SOURCE_CHANNEL_META,
  type CustomerView,
  type UpsertCustomerRequest,
} from '../../models/customer/customerTypes';
import { useAppStore } from '../../models/store/useAppStore';
import { Badge } from '../ui/Badge';
import { Button } from '../ui/Button';
import { Card } from '../ui/Card';
import { CustomerDetailDrawer } from './CustomerDetailDrawer';
import { CustomerEmbedAndApiPanel } from './CustomerEmbedAndApiPanel';
import { CustomerFormModal } from './CustomerFormModal';

export interface CustomersWorkspaceViewProps {
  api?: CustomerApi;
}

export const CustomersWorkspaceView: React.FC<CustomersWorkspaceViewProps> = ({ api }) => {
  const { showToast } = useAppStore();
  const controller = useCustomerController({
    api,
    onNotify: showToast,
  });

  const [activeTab, setActiveTab] = useState<'hub' | 'embed_api'>('hub');
  const [formModalState, setFormModalState] = useState<{ open: boolean; customer: CustomerView | null }>({
    open: false,
    customer: null,
  });

  const externalAndEmbedCount =
    (controller.stats?.fromWebsiteEmbed ?? 0) + (controller.stats?.fromExternalSystems ?? 0);

  const kpiCards = [
    {
      label: 'Tổng khách hàng',
      value: controller.stats?.totalCustomers ?? 0,
      subtext: `${controller.stats?.withVerifiedContact ?? 0} hồ sơ có liên hệ xác thực`,
      icon: Users,
    },
    {
      label: 'Thu thập từ Chat',
      value: controller.stats?.fromWidgetChat ?? 0,
      subtext: 'Tự động trích xuất từ hội thoại AI',
      icon: MessageSquare,
    },
    {
      label: 'Từ Web nhúng & Hệ thống ngoài',
      value: externalAndEmbedCount,
      subtext: `Web nhúng: ${controller.stats?.fromWebsiteEmbed ?? 0} • API ngoài: ${controller.stats?.fromExternalSystems ?? 0}`,
      icon: Globe2,
    },
    {
      label: 'Khách hàng tiềm năng (Qualified)',
      value: controller.stats?.qualifiedLeads ?? 0,
      subtext: 'Sẵn sàng chuyển giao CSKH / Sales',
      icon: Sparkles,
    },
  ];

  const hasActiveFilters = Boolean(
    controller.filters.q || controller.filters.leadStatus || controller.filters.sourceChannel,
  );

  const handleSaveCustomer = async (payload: UpsertCustomerRequest) => {
    if (formModalState.customer) {
      const updated = await controller.updateCustomer(formModalState.customer.id, payload);
      if (updated) setFormModalState({ open: false, customer: null });
    } else {
      const created = await controller.createCustomer(payload);
      if (created) setFormModalState({ open: false, customer: null });
    }
  };

  return (
    <div className="flex-1 overflow-y-auto bg-canvas-light p-6 sm:p-8 space-y-6 dark:bg-canvas-dark">
      {/* Workspace Header */}
      <div className="flex flex-wrap items-start justify-between gap-4">
        <div>
          <h1 className="flex items-center gap-2.5 text-2xl font-bold text-slate-900 dark:text-slate-100">
            <Users className="h-6 w-6 text-cobalt-600" />
            Khách hàng & Dữ liệu 360°
          </h1>
          <p className="mt-1 text-sm text-slate-500 dark:text-slate-400">
            Hợp nhất hồ sơ khách hàng tự động từ AI Chat, mã nhúng Website đối tác và REST API hệ thống ngoài.
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-2.5">
          <Button variant="outline" size="sm" onClick={() => void controller.refreshAll()}>
            <RefreshCw className="h-4 w-4" />
            Làm mới
          </Button>
          <Button
            variant="primary"
            size="sm"
            onClick={() => setFormModalState({ open: true, customer: null })}
          >
            <Plus className="h-4 w-4" />
            Thêm khách hàng
          </Button>
        </div>
      </div>

      {/* Primary Navigation Tabs */}
      <div
        role="tablist"
        aria-label="Chế độ quản lý khách hàng"
        className="inline-flex flex-wrap gap-1 rounded-2xl border border-slate-200/80 bg-white p-1.5 shadow-2xs dark:border-slate-800 dark:bg-slate-900/80"
      >
        <button
          type="button"
          role="tab"
          aria-selected={activeTab === 'hub'}
          onClick={() => setActiveTab('hub')}
          className={`inline-flex items-center gap-2 rounded-xl px-4 py-2 text-xs font-bold transition-all ${
            activeTab === 'hub'
              ? 'bg-cobalt-600 text-white shadow-sm'
              : 'text-slate-600 hover:bg-slate-100 hover:text-slate-900 dark:text-slate-300 dark:hover:bg-slate-800'
          }`}
        >
          <Users className="h-4 w-4" />
          Hồ sơ Khách hàng (Customer Hub)
        </button>

        <button
          type="button"
          role="tab"
          aria-selected={activeTab === 'embed_api'}
          onClick={() => setActiveTab('embed_api')}
          className={`inline-flex items-center gap-2 rounded-xl px-4 py-2 text-xs font-bold transition-all ${
            activeTab === 'embed_api'
              ? 'bg-cobalt-600 text-white shadow-sm'
              : 'text-slate-600 hover:bg-slate-100 hover:text-slate-900 dark:text-slate-300 dark:hover:bg-slate-800'
          }`}
        >
          <Code2 className="h-4 w-4" />
          Nhúng vào Website khác & API Hệ thống ngoài
        </button>
      </div>

      {activeTab === 'hub' ? (
        <div className="space-y-6">
          {/* 4 KPI Cards */}
          <div className="grid grid-cols-1 gap-4 sm:grid-cols-2 xl:grid-cols-4">
            {kpiCards.map(card => {
              const Icon = card.icon;
              return (
                <Card key={card.label} className="p-4">
                  <div className="flex items-center justify-between text-xs font-medium text-slate-500 dark:text-slate-400">
                    <span>{card.label}</span>
                    <div className="rounded-xl bg-cobalt-50 p-2 text-cobalt-600 dark:bg-cobalt-950/60 dark:text-cobalt-400">
                      <Icon className="h-4 w-4" />
                    </div>
                  </div>
                  <p className="mt-2 text-2xl font-bold text-slate-900 dark:text-slate-100">
                    {controller.loadingStats && !controller.stats ? '…' : card.value}
                  </p>
                  <p className="mt-1 text-[11px] text-slate-400">{card.subtext}</p>
                </Card>
              );
            })}
          </div>

          {/* Search & Filters Bar */}
          <Card className="p-4">
            <div className="flex flex-wrap items-center gap-3">
              <div className="relative min-w-60 flex-1">
                <Search className="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-slate-400" />
                <input
                  type="search"
                  aria-label="Tìm kiếm khách hàng"
                  value={controller.filters.q}
                  onChange={e => controller.setSearchQuery(e.target.value)}
                  placeholder="Tìm theo họ tên, email, SĐT, công ty, mã External ID hoặc nhu cầu..."
                  className="w-full rounded-xl border border-slate-200 bg-white py-2 pl-9 pr-3 text-sm dark:border-slate-700 dark:bg-slate-900"
                />
              </div>

              <select
                aria-label="Lọc theo trạng thái Lead"
                value={controller.filters.leadStatus}
                onChange={e => controller.setLeadStatusFilter(e.target.value)}
                className="rounded-xl border border-slate-200 bg-white px-3 py-2 text-xs font-semibold text-slate-700 dark:border-slate-700 dark:bg-slate-900 dark:text-slate-200"
              >
                <option value="">Tất cả trạng thái Lead</option>
                {CUSTOMER_LEAD_STATUSES.map(status => (
                  <option key={status} value={status}>
                    {status} — {LEAD_STATUS_META[status].label}
                  </option>
                ))}
              </select>

              <select
                aria-label="Lọc theo nguồn thu thập"
                value={controller.filters.sourceChannel}
                onChange={e => controller.setSourceChannelFilter(e.target.value)}
                className="rounded-xl border border-slate-200 bg-white px-3 py-2 text-xs font-semibold text-slate-700 dark:border-slate-700 dark:bg-slate-900 dark:text-slate-200"
              >
                <option value="">Tất cả nguồn thu thập</option>
                {CUSTOMER_SOURCE_CHANNELS.map(channel => (
                  <option key={channel} value={channel}>
                    {channel} — {SOURCE_CHANNEL_META[channel].label}
                  </option>
                ))}
              </select>

              {hasActiveFilters && (
                <Button variant="ghost" size="sm" onClick={controller.resetFilters}>
                  <RotateCcw className="h-3.5 w-3.5" />
                  Xóa lọc
                </Button>
              )}
            </div>
          </Card>

          {/* Error Banner */}
          {controller.error && (
            <div role="alert" className="rounded-2xl border border-rose-200 bg-rose-50 px-4 py-3 text-xs font-medium text-rose-700 dark:border-rose-800 dark:bg-rose-950/40 dark:text-rose-300">
              {controller.error}
            </div>
          )}

          {/* Concrete Customer Table */}
          <Card className="overflow-hidden">
            <div className="overflow-x-auto">
              <table className="w-full text-left text-xs">
                <thead className="border-b border-slate-200/80 bg-slate-50/90 text-[11px] font-bold uppercase tracking-wider text-slate-500 dark:border-slate-800 dark:bg-slate-900/80 dark:text-slate-400">
                  <tr>
                    <th className="p-4">Họ tên</th>
                    <th className="p-4">Email & SĐT</th>
                    <th className="p-4">Công ty & Quốc gia</th>
                    <th className="p-4">Nguồn thu thập</th>
                    <th className="p-4">Nhu cầu / Tóm tắt tin nhắn gần nhất</th>
                    <th className="p-4 text-center">Số lượt tin nhắn</th>
                    <th className="p-4">Trạng thái Lead</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-100 dark:divide-slate-800">
                  {controller.customers.map(customer => {
                    const statusMeta = LEAD_STATUS_META[customer.leadStatus] ?? LEAD_STATUS_META.NEW;
                    const channelMeta = SOURCE_CHANNEL_META[customer.sourceChannel] ?? SOURCE_CHANNEL_META.MANUAL;
                    const isSelected = controller.selectedCustomerId === customer.id;

                    return (
                      <tr
                        key={customer.id}
                        onClick={() => void controller.selectCustomer(customer.id)}
                        className={`cursor-pointer transition-colors ${
                          isSelected
                            ? 'bg-cobalt-50/60 dark:bg-cobalt-950/30'
                            : 'hover:bg-slate-50/80 dark:hover:bg-slate-900/50'
                        }`}
                      >
                        <td className="p-4">
                          <div className="font-bold text-sm text-slate-900 dark:text-slate-100">
                            {customer.fullName || 'Khách hàng ẩn danh'}
                          </div>
                          {customer.externalId && (
                            <span className="mt-0.5 inline-block font-mono text-[11px] text-slate-400">
                              ID: {customer.externalId}
                            </span>
                          )}
                        </td>

                        <td className="p-4">
                          <p className="font-medium text-slate-800 dark:text-slate-200">{customer.email || '—'}</p>
                          <p className="mt-0.5 font-mono text-[11px] text-slate-500">{customer.phone || '—'}</p>
                        </td>

                        <td className="p-4">
                          <p className="font-medium text-slate-800 dark:text-slate-200">{customer.company || '—'}</p>
                          <p className="mt-0.5 text-[11px] text-slate-500">{customer.country || '—'}</p>
                        </td>

                        <td className="p-4">
                          <Badge variant={channelMeta.badgeVariant} size="sm">
                            {channelMeta.label}
                          </Badge>
                          <p className="mt-0.5 font-mono text-[10.5px] text-slate-400">{customer.sourceChannel}</p>
                        </td>

                        <td className="p-4 max-w-xs">
                          <p className="line-clamp-2 text-slate-700 dark:text-slate-200">
                            {customer.interestsSummary || customer.lastMessagePreview || '—'}
                          </p>
                          {customer.tags.length > 0 && (
                            <div className="mt-1 flex flex-wrap gap-1">
                              {customer.tags.slice(0, 3).map(tag => (
                                <span
                                  key={tag}
                                  className="rounded bg-slate-100 px-1.5 py-0.5 text-[10px] font-medium text-slate-600 dark:bg-slate-800 dark:text-slate-300"
                                >
                                  #{tag}
                                </span>
                              ))}
                            </div>
                          )}
                        </td>

                        <td className="p-4 text-center">
                          <span className="inline-flex min-w-7 items-center justify-center rounded-full bg-slate-100 px-2 py-0.5 font-bold text-slate-700 dark:bg-slate-800 dark:text-slate-200">
                            {customer.messageCount}
                          </span>
                        </td>

                        <td className="p-4">
                          <div className="flex flex-col items-start gap-1">
                            <Badge variant={statusMeta.badgeVariant} size="sm">
                              {statusMeta.label}
                            </Badge>
                            <Badge
                              variant={customer.consentGiven ? 'confirmed' : 'outline'}
                              size="sm"
                            >
                              {customer.consentGiven ? 'Đã đồng ý PDPA' : 'Chưa xác nhận PDPA'}
                            </Badge>
                          </div>
                        </td>
                      </tr>
                    );
                  })}
                </tbody>
              </table>

              {controller.loadingList && controller.customers.length === 0 && (
                <div className="p-8 text-center text-sm text-slate-500">
                  Đang tải danh sách khách hàng...
                </div>
              )}

              {!controller.loadingList && controller.customers.length === 0 && (
                <div className="p-10 text-center space-y-3">
                  <p className="text-sm font-semibold text-slate-700 dark:text-slate-200">
                    Chưa có hồ sơ khách hàng phù hợp.
                  </p>
                  <p className="mx-auto max-w-md text-xs text-slate-500">
                    Khách hàng sẽ được thu thập tự động khi trò chuyện với AI Widget, gửi form từ mã nhúng Website hoặc đồng bộ qua REST API.
                  </p>
                  <div className="flex justify-center gap-2 pt-1">
                    <Button
                      variant="primary"
                      size="sm"
                      onClick={() => setFormModalState({ open: true, customer: null })}
                    >
                      <Plus className="h-4 w-4" />
                      Thêm khách hàng đầu tiên
                    </Button>
                    <Button variant="outline" size="sm" onClick={() => setActiveTab('embed_api')}>
                      <Code2 className="h-4 w-4" />
                      Lấy mã nhúng & API
                    </Button>
                  </div>
                </div>
              )}
            </div>

            {/* Pagination Footer */}
            {controller.pageInfo.totalElements > 0 && (
              <div className="flex flex-wrap items-center justify-between gap-3 border-t border-slate-100 px-4 py-3 text-xs text-slate-500 dark:border-slate-800">
                <span>
                  Tổng cộng <strong>{controller.pageInfo.totalElements}</strong> khách hàng • Trang{' '}
                  <strong>{controller.pageInfo.page + 1}</strong> / {Math.max(1, controller.pageInfo.totalPages)}
                </span>
                <div className="flex items-center gap-1.5">
                  <Button
                    variant="outline"
                    size="sm"
                    disabled={controller.pageInfo.page <= 0}
                    onClick={() => controller.setPage(controller.pageInfo.page - 1)}
                  >
                    <ChevronLeft className="h-3.5 w-3.5" />
                    Trước
                  </Button>
                  <Button
                    variant="outline"
                    size="sm"
                    disabled={controller.pageInfo.page + 1 >= controller.pageInfo.totalPages}
                    onClick={() => controller.setPage(controller.pageInfo.page + 1)}
                  >
                    Sau
                    <ChevronRight className="h-3.5 w-3.5" />
                  </Button>
                </div>
              </div>
            )}
          </Card>
        </div>
      ) : (
        <CustomerEmbedAndApiPanel
          keys={controller.keys}
          loadingKeys={controller.loadingKeys}
          creatingKey={controller.creatingKey}
          revokingKeyId={controller.revokingKeyId}
          newlyCreatedKey={controller.newlyCreatedKey}
          mintingViewerToken={controller.mintingViewerToken}
          mintedViewerToken={controller.mintedViewerToken}
          onCreateKey={controller.createIngestionKey}
          onDismissCreatedKey={controller.dismissCreatedKeyBanner}
          onRevokeKey={controller.revokeIngestionKey}
          onCreateViewerToken={controller.createViewerToken}
          onNotify={showToast}
        />
      )}

      {/* 360° Customer Detail Drawer */}
      {controller.selectedCustomerId && (
        <CustomerDetailDrawer
          detail={controller.selectedDetail}
          piiAuditLogs={controller.selectedPiiAudit}
          loading={controller.loadingDetail}
          loadingPiiAudit={controller.loadingPiiAudit}
          saving={controller.savingCustomer}
          deleting={controller.deletingCustomerId === controller.selectedCustomerId}
          purging={controller.purgingCustomerId === controller.selectedCustomerId}
          onClose={() => void controller.selectCustomer(null)}
          onEdit={customer => setFormModalState({ open: true, customer })}
          onChangeStatus={controller.updateCustomerLeadStatus}
          onDelete={controller.deleteCustomer}
          onPurge={controller.purgeCustomer}
        />
      )}

      {/* Create / Edit Customer Form Modal */}
      {formModalState.open && (
        <CustomerFormModal
          initialCustomer={formModalState.customer}
          busy={controller.savingCustomer}
          onClose={() => setFormModalState({ open: false, customer: null })}
          onSubmit={handleSaveCustomer}
        />
      )}
    </div>
  );
};
