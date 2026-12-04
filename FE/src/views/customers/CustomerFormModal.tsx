import React, { useEffect, useId, useState } from 'react';
import { Plus, Trash2, X } from 'lucide-react';
import {
  CUSTOMER_LEAD_STATUSES,
  CUSTOMER_SOURCE_CHANNELS,
  LEAD_STATUS_META,
  SOURCE_CHANNEL_META,
  customAttributesToEntries,
  entriesToCustomAttributes,
  parseTagsInput,
  type CustomAttributeEntry,
  type CustomerLeadStatus,
  type CustomerSourceChannel,
  type CustomerView,
  type UpsertCustomerRequest,
} from '../../models/customer/customerTypes';
import { Button } from '../ui/Button';

export interface CustomerFormModalProps {
  initialCustomer?: CustomerView | null;
  busy?: boolean;
  onClose: () => void;
  onSubmit: (payload: UpsertCustomerRequest) => Promise<void> | void;
}

export const CustomerFormModal: React.FC<CustomerFormModalProps> = ({
  initialCustomer,
  busy = false,
  onClose,
  onSubmit,
}) => {
  const titleId = useId();
  const isEdit = Boolean(initialCustomer);

  const [fullName, setFullName] = useState(initialCustomer?.fullName ?? '');
  const [email, setEmail] = useState(initialCustomer?.email ?? '');
  const [phone, setPhone] = useState(initialCustomer?.phone ?? '');
  const [company, setCompany] = useState(initialCustomer?.company ?? '');
  const [country, setCountry] = useState(initialCustomer?.country ?? 'VN');
  const [externalId, setExternalId] = useState(initialCustomer?.externalId ?? '');
  const [leadStatus, setLeadStatus] = useState<CustomerLeadStatus>(initialCustomer?.leadStatus ?? 'NEW');
  const [sourceChannel, setSourceChannel] = useState<CustomerSourceChannel>(initialCustomer?.sourceChannel ?? 'MANUAL');
  const [sourceUrl, setSourceUrl] = useState(initialCustomer?.sourceUrl ?? '');
  const [interestsSummary, setInterestsSummary] = useState(initialCustomer?.interestsSummary ?? '');
  const [tagsRaw, setTagsRaw] = useState((initialCustomer?.tags ?? []).join(', '));
  const [notes, setNotes] = useState(initialCustomer?.notes ?? '');
  const [consentGiven, setConsentGiven] = useState(Boolean(initialCustomer?.consentGiven));
  const [attrEntries, setAttrEntries] = useState<CustomAttributeEntry[]>(() => {
    const existing = customAttributesToEntries(initialCustomer?.customAttributes);
    return existing.length > 0 ? existing : [{ key: '', value: '' }];
  });
  const [validationError, setValidationError] = useState<string | null>(null);

  useEffect(() => {
    const handleKeyDown = (event: KeyboardEvent) => {
      if (event.key === 'Escape' && !busy) {
        onClose();
      }
    };
    window.addEventListener('keydown', handleKeyDown);
    return () => window.removeEventListener('keydown', handleKeyDown);
  }, [busy, onClose]);

  const handleAttrChange = (index: number, field: 'key' | 'value', value: string) => {
    setAttrEntries(prev => prev.map((item, idx) => (idx === index ? { ...item, [field]: value } : item)));
  };

  const addAttrRow = () => {
    setAttrEntries(prev => [...prev, { key: '', value: '' }]);
  };

  const removeAttrRow = (index: number) => {
    setAttrEntries(prev => (prev.length <= 1 ? [{ key: '', value: '' }] : prev.filter((_, idx) => idx !== index)));
  };

  const handleSubmit = async (event: React.FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    if (!fullName.trim() && !email.trim() && !phone.trim() && !externalId.trim()) {
      setValidationError('Vui lòng nhập ít nhất Họ tên, Email, Số điện thoại hoặc External ID.');
      return;
    }
    setValidationError(null);

    const payload: UpsertCustomerRequest = {
      fullName: fullName.trim() || undefined,
      email: email.trim() || undefined,
      phone: phone.trim() || undefined,
      company: company.trim() || undefined,
      country: country.trim() || undefined,
      externalId: externalId.trim() || undefined,
      leadStatus,
      sourceChannel,
      sourceUrl: sourceUrl.trim() || undefined,
      interestsSummary: interestsSummary.trim() || undefined,
      tags: parseTagsInput(tagsRaw),
      customAttributes: entriesToCustomAttributes(attrEntries),
      notes: notes.trim() || undefined,
      consentGiven,
      consentSource: consentGiven ? (initialCustomer?.consentSource || 'ADMIN_MANUAL') : undefined,
    };

    await onSubmit(payload);
  };

  return (
    <div
      className="fixed inset-0 z-50 flex items-center justify-center bg-slate-950/55 p-4 backdrop-blur-xs"
      role="dialog"
      aria-modal="true"
      aria-labelledby={titleId}
      onClick={event => {
        if (event.target === event.currentTarget && !busy) onClose();
      }}
    >
      <div className="max-h-[92dvh] w-full max-w-2xl overflow-y-auto rounded-2xl border border-slate-200 bg-white p-6 text-slate-900 shadow-2xl dark:border-slate-700 dark:bg-slate-900 dark:text-slate-100">
        <div className="mb-5 flex items-start justify-between gap-4 border-b border-slate-100 pb-4 dark:border-slate-800">
          <div>
            <h2 id={titleId} className="text-lg font-bold">
              {isEdit ? 'Chỉnh sửa hồ sơ khách hàng' : 'Thêm hồ sơ khách hàng mới'}
            </h2>
            <p className="mt-0.5 text-xs text-slate-500 dark:text-slate-400">
              Lưu trữ thông tin định danh, nhu cầu, nguồn thu thập và thuộc tính mở rộng 360°.
            </p>
          </div>
          <button
            type="button"
            onClick={onClose}
            disabled={busy}
            aria-label="Đóng biểu mẫu khách hàng"
            className="rounded-lg p-1.5 text-slate-400 hover:bg-slate-100 hover:text-slate-600 disabled:opacity-40 dark:hover:bg-slate-800 dark:hover:text-slate-200"
          >
            <X className="h-4 w-4" />
          </button>
        </div>

        {validationError && (
          <div role="alert" className="mb-4 rounded-xl border border-rose-200 bg-rose-50 px-3.5 py-2.5 text-xs font-medium text-rose-700 dark:border-rose-800 dark:bg-rose-950/50 dark:text-rose-300">
            {validationError}
          </div>
        )}

        <form onSubmit={handleSubmit} className="space-y-4">
          <div className="grid gap-3 sm:grid-cols-2">
            <label className="block">
              <span className="mb-1 block text-xs font-semibold text-slate-600 dark:text-slate-300">Họ và tên</span>
              <input
                type="text"
                maxLength={160}
                value={fullName}
                onChange={e => setFullName(e.target.value)}
                placeholder="Nguyễn Minh Châu"
                className="w-full rounded-xl border border-slate-200 bg-white px-3 py-2 text-sm dark:border-slate-700 dark:bg-slate-950"
              />
            </label>

            <label className="block">
              <span className="mb-1 block text-xs font-semibold text-slate-600 dark:text-slate-300">External ID (Mã CRM/ERP)</span>
              <input
                type="text"
                maxLength={120}
                value={externalId}
                onChange={e => setExternalId(e.target.value)}
                placeholder="CRM-88421"
                className="w-full rounded-xl border border-slate-200 bg-white px-3 py-2 text-sm font-mono dark:border-slate-700 dark:bg-slate-950"
              />
            </label>

            <label className="block">
              <span className="mb-1 block text-xs font-semibold text-slate-600 dark:text-slate-300">Email</span>
              <input
                type="email"
                maxLength={190}
                value={email}
                onChange={e => setEmail(e.target.value)}
                placeholder="khachhang@congty.vn"
                className="w-full rounded-xl border border-slate-200 bg-white px-3 py-2 text-sm dark:border-slate-700 dark:bg-slate-950"
              />
            </label>

            <label className="block">
              <span className="mb-1 block text-xs font-semibold text-slate-600 dark:text-slate-300">Số điện thoại</span>
              <input
                type="tel"
                maxLength={40}
                value={phone}
                onChange={e => setPhone(e.target.value)}
                placeholder="+84901234567"
                className="w-full rounded-xl border border-slate-200 bg-white px-3 py-2 text-sm dark:border-slate-700 dark:bg-slate-950"
              />
            </label>

            <label className="block">
              <span className="mb-1 block text-xs font-semibold text-slate-600 dark:text-slate-300">Công ty / Tổ chức</span>
              <input
                type="text"
                maxLength={180}
                value={company}
                onChange={e => setCompany(e.target.value)}
                placeholder="Công ty Cổ phần Đại Dương Xanh"
                className="w-full rounded-xl border border-slate-200 bg-white px-3 py-2 text-sm dark:border-slate-700 dark:bg-slate-950"
              />
            </label>

            <label className="block">
              <span className="mb-1 block text-xs font-semibold text-slate-600 dark:text-slate-300">Quốc gia</span>
              <input
                type="text"
                maxLength={60}
                value={country}
                onChange={e => setCountry(e.target.value)}
                placeholder="VN"
                className="w-full rounded-xl border border-slate-200 bg-white px-3 py-2 text-sm dark:border-slate-700 dark:bg-slate-950"
              />
            </label>

            <label className="block">
              <span className="mb-1 block text-xs font-semibold text-slate-600 dark:text-slate-300">Trạng thái Lead</span>
              <select
                value={leadStatus}
                onChange={e => setLeadStatus(e.target.value as CustomerLeadStatus)}
                className="w-full rounded-xl border border-slate-200 bg-white px-3 py-2 text-sm dark:border-slate-700 dark:bg-slate-950"
              >
                {CUSTOMER_LEAD_STATUSES.map(status => (
                  <option key={status} value={status}>
                    {status} — {LEAD_STATUS_META[status].label}
                  </option>
                ))}
              </select>
            </label>

            <label className="block">
              <span className="mb-1 block text-xs font-semibold text-slate-600 dark:text-slate-300">Nguồn thu thập</span>
              <select
                value={sourceChannel}
                onChange={e => setSourceChannel(e.target.value as CustomerSourceChannel)}
                className="w-full rounded-xl border border-slate-200 bg-white px-3 py-2 text-sm dark:border-slate-700 dark:bg-slate-950"
              >
                {CUSTOMER_SOURCE_CHANNELS.map(channel => (
                  <option key={channel} value={channel}>
                    {channel} — {SOURCE_CHANNEL_META[channel].label}
                  </option>
                ))}
              </select>
            </label>
          </div>

          <label className="block">
            <span className="mb-1 block text-xs font-semibold text-slate-600 dark:text-slate-300">URL trang nguồn thu thập</span>
            <input
              type="url"
              maxLength={500}
              value={sourceUrl}
              onChange={e => setSourceUrl(e.target.value)}
              placeholder="https://website.vn/landing-page"
              className="w-full rounded-xl border border-slate-200 bg-white px-3 py-2 text-sm dark:border-slate-700 dark:bg-slate-950"
            />
          </label>

          <label className="block">
            <span className="mb-1 block text-xs font-semibold text-slate-600 dark:text-slate-300">Nhu cầu / Tóm tắt mối quan tâm</span>
            <input
              type="text"
              maxLength={500}
              value={interestsSummary}
              onChange={e => setInterestsSummary(e.target.value)}
              placeholder="Quan tâm gói eSIM doanh nghiệp Châu Á & tích hợp API"
              className="w-full rounded-xl border border-slate-200 bg-white px-3 py-2 text-sm dark:border-slate-700 dark:bg-slate-950"
            />
          </label>

          <label className="block">
            <span className="mb-1 block text-xs font-semibold text-slate-600 dark:text-slate-300">Nhãn phân loại (Tags, phân tách bằng dấu phẩy)</span>
            <input
              type="text"
              maxLength={300}
              value={tagsRaw}
              onChange={e => setTagsRaw(e.target.value)}
              placeholder="b2b, vip, esim-asia"
              className="w-full rounded-xl border border-slate-200 bg-white px-3 py-2 text-sm dark:border-slate-700 dark:bg-slate-950"
            />
          </label>

          <div className="space-y-2 rounded-xl border border-slate-200/80 bg-slate-50/70 p-3.5 dark:border-slate-800 dark:bg-slate-950/50">
            <div className="flex items-center justify-between">
              <span className="text-xs font-semibold text-slate-700 dark:text-slate-300">
                Thuộc tính mở rộng (Custom Attributes)
              </span>
              <button
                type="button"
                onClick={addAttrRow}
                className="inline-flex items-center gap-1 text-xs font-semibold text-cobalt-600 hover:text-cobalt-700 dark:text-cobalt-400"
              >
                <Plus className="h-3.5 w-3.5" />
                Thêm trường
              </button>
            </div>
            <div className="space-y-2">
              {attrEntries.map((entry, idx) => (
                <div key={idx} className="flex items-center gap-2">
                  <input
                    type="text"
                    value={entry.key}
                    onChange={e => handleAttrChange(idx, 'key', e.target.value)}
                    placeholder="Tên trường (vd: crmTier)"
                    aria-label={`Tên thuộc tính ${idx + 1}`}
                    className="w-2/5 rounded-lg border border-slate-200 bg-white px-2.5 py-1.5 text-xs font-mono dark:border-slate-700 dark:bg-slate-900"
                  />
                  <input
                    type="text"
                    value={entry.value}
                    onChange={e => handleAttrChange(idx, 'value', e.target.value)}
                    placeholder="Giá trị (vd: Gold)"
                    aria-label={`Giá trị thuộc tính ${idx + 1}`}
                    className="flex-1 rounded-lg border border-slate-200 bg-white px-2.5 py-1.5 text-xs dark:border-slate-700 dark:bg-slate-900"
                  />
                  <button
                    type="button"
                    onClick={() => removeAttrRow(idx)}
                    aria-label={`Xóa thuộc tính ${idx + 1}`}
                    className="rounded-lg p-1.5 text-slate-400 hover:bg-rose-50 hover:text-rose-600 dark:hover:bg-rose-950/40"
                  >
                    <Trash2 className="h-3.5 w-3.5" />
                  </button>
                </div>
              ))}
            </div>
          </div>

          <label className="block">
            <span className="mb-1 block text-xs font-semibold text-slate-600 dark:text-slate-300">Ghi chú nội bộ</span>
            <textarea
              rows={3}
              maxLength={2000}
              value={notes}
              onChange={e => setNotes(e.target.value)}
              placeholder="Ghi chú lịch hẹn tư vấn, người phụ trách hoặc điều khoản báo giá..."
              className="w-full rounded-xl border border-slate-200 bg-white px-3 py-2 text-sm dark:border-slate-700 dark:bg-slate-950"
            />
          </label>

          <label className="flex items-center gap-2.5 rounded-xl border border-slate-200/80 bg-slate-50/70 px-3.5 py-2.5 text-xs font-medium text-slate-700 dark:border-slate-800 dark:bg-slate-950/50 dark:text-slate-200">
            <input
              type="checkbox"
              checked={consentGiven}
              onChange={e => setConsentGiven(e.target.checked)}
              className="rounded border-slate-300 text-cobalt-600"
            />
            <span>Khách hàng đã đồng ý cho phép lưu trữ & xử lý dữ liệu cá nhân (PDPA / Nghị định 13)</span>
          </label>

          <div className="flex items-center justify-end gap-2.5 border-t border-slate-100 pt-4 dark:border-slate-800">
            <Button type="button" variant="outline" onClick={onClose} disabled={busy}>
              Hủy
            </Button>
            <Button type="submit" variant="primary" loading={busy}>
              {isEdit ? 'Lưu cập nhật' : 'Tạo khách hàng'}
            </Button>
          </div>
        </form>
      </div>
    </div>
  );
};
