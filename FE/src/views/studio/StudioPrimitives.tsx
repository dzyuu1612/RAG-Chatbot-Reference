import React from 'react';
import {
  AlertTriangle,
  Boxes,
  CheckCircle2,
  ChevronDown,
  ChevronRight,
  ClipboardPaste,
  Plus,
  Search,
  Upload,
  X,
} from 'lucide-react';
import { BlueAiApiError } from '../../models/api/blueAiApi';

export const inputClass =
  'w-full rounded-xl border border-slate-200 bg-white px-3 py-2 text-sm text-slate-800 shadow-sm placeholder:text-slate-400 focus:border-cobalt-400 dark:border-slate-700 dark:bg-slate-900 dark:text-slate-100';
export const labelClass =
  'mb-1.5 block text-[11px] font-bold uppercase tracking-wider text-slate-500 dark:text-slate-400';

/** Formats API and runtime errors into user-facing Vietnamese guidance. */
export function errorMessage(error: unknown): string {
  if (error instanceof BlueAiApiError && error.code === 'WIDGET_DOCUMENT_UNAVAILABLE') {
    return `${error.message} Hãy chuyển sang tab "BlueAI chính" và bấm "Bỏ tài liệu không còn khả dụng" để xoá tài liệu không hợp lệ rồi thử lại.`;
  }
  return error instanceof Error ? error.message : 'Đã xảy ra lỗi khi kết nối BlueAI Custom.';
}

export interface EditorLayoutProps {
  title: string;
  description: string;
  items: { title: string; subtitle: string }[];
  selected: number;
  onSelect: (index: number) => void;
  onAdd: () => void;
  addLabel: string;
  onImport?: () => void;
  importLabel?: string;
  children: React.ReactNode;
}

/** Shared master-detail shell used by the Intents and Entities editors. */
export function EditorLayout({
  title,
  description,
  items,
  selected,
  onSelect,
  onAdd,
  addLabel,
  onImport,
  importLabel,
  children,
}: EditorLayoutProps) {
  const [search, setSearch] = React.useState('');
  const normalizedSearch = search.trim().toLocaleLowerCase();
  const visibleItems = items
    .map((item, index) => ({ item, index }))
    .filter(({ item }) => `${item.title} ${item.subtitle}`.toLocaleLowerCase().includes(normalizedSearch));

  return (
    <div className="mx-auto grid max-w-7xl gap-5 lg:grid-cols-[300px_minmax(0,1fr)]">
      <aside className="overflow-hidden rounded-2xl border border-slate-200 bg-white shadow-sm dark:border-slate-800 dark:bg-[#0B1324]">
        <div className="border-b border-slate-200 p-4 dark:border-slate-800">
          <h1 className="text-lg font-black">
            {title} <span className="text-sm font-medium text-slate-400">({items.length})</span>
          </h1>
          <p className="mt-1 text-xs leading-5 text-slate-500">{description}</p>
          <div className={`mt-4 grid gap-2 ${onImport ? 'grid-cols-[1fr_auto]' : 'grid-cols-1'}`}>
            <button
              type="button"
              onClick={() => { setSearch(''); onAdd(); }}
              className="inline-flex w-full items-center justify-center gap-2 rounded-xl bg-cobalt-600 px-3 py-2.5 text-xs font-bold text-white hover:bg-cobalt-700"
            >
              <Plus className="h-4 w-4" />{addLabel}
            </button>
            {onImport && (
              <button
                type="button"
                onClick={onImport}
                className="inline-flex items-center justify-center gap-2 rounded-xl border border-slate-200 px-3 py-2.5 text-xs font-bold text-slate-700 hover:border-cobalt-300 hover:text-cobalt-700 dark:border-slate-700 dark:text-slate-200"
                title={importLabel}
              >
                <Upload className="h-4 w-4" />
                <span>{importLabel?.replace(' mẫu câu', '').replace(' từ điển', '') || 'Nhập'}</span>
              </button>
            )}
          </div>
          <label className="relative mt-3 block">
            <Search className="pointer-events-none absolute left-3 top-2.5 h-4 w-4 text-slate-400" />
            <input
              value={search}
              onChange={event => setSearch(event.target.value)}
              className={`${inputClass} pl-9`}
              placeholder={`Tìm ${title.toLocaleLowerCase()}`}
              aria-label={`Tìm ${title}`}
            />
          </label>
          <p className="mt-1.5 text-[11px] text-slate-500" aria-live="polite">{visibleItems.length} / {items.length} mục</p>
        </div>
        <div className="max-h-[58vh] overflow-y-auto p-2">
          {items.length === 0 ? (
            <p className="px-3 py-8 text-center text-xs text-slate-400">Chưa có dữ liệu.</p>
          ) : visibleItems.length === 0 ? (
            <p className="px-3 py-8 text-center text-xs text-slate-400">Không tìm thấy mục phù hợp.</p>
          ) : (
            visibleItems.map(({ item, index }) => (
              <button
                key={`${item.title}-${index}`}
                type="button"
                onClick={() => onSelect(index)}
                className={`mb-1 flex w-full items-center gap-3 rounded-xl px-3 py-3 text-left ${
                  selected === index
                    ? 'bg-cobalt-50 text-cobalt-800 dark:bg-cobalt-950 dark:text-cobalt-200'
                    : 'hover:bg-slate-50 dark:hover:bg-slate-800/60'
                }`}
              >
                <div className="min-w-0 flex-1">
                  <p className="truncate text-sm font-bold">{item.title}</p>
                  <p className="mt-0.5 truncate text-[11px] text-slate-500">{item.subtitle}</p>
                </div>
                <ChevronRight className="h-4 w-4 shrink-0 text-slate-400" />
              </button>
            ))
          )}
        </div>
      </aside>
      <main className="min-w-0 rounded-2xl border border-slate-200 bg-white p-5 shadow-sm dark:border-slate-800 dark:bg-[#0B1324] sm:p-6">
        {children}
      </main>
    </div>
  );
}

export interface SearchableSelectProps {
  label: string;
  value: string;
  options: { value: string; label: string }[];
  onChange: (value: string) => void;
  emptyLabel: string;
  disabled?: boolean;
}

/** Accessible searchable dropdown capped at 60 visible matches. */
export function SearchableSelect({
  label,
  value,
  options,
  onChange,
  emptyLabel,
  disabled = false,
}: SearchableSelectProps) {
  const [open, setOpen] = React.useState(false);
  const [query, setQuery] = React.useState('');
  const [active, setActive] = React.useState(0);
  const searchRef = React.useRef<HTMLInputElement>(null);
  const allOptions = [{ value: '', label: emptyLabel }, ...options];
  const normalizedQuery = query.trim().toLocaleLowerCase();
  const matches = allOptions.filter(option => option.label.toLocaleLowerCase().includes(normalizedQuery));
  const visibleOptions = matches.slice(0, 60);
  const selectedLabel = allOptions.find(option => option.value === value)?.label || value || emptyLabel;
  const choose = (nextValue: string) => { onChange(nextValue); setOpen(false); setQuery(''); setActive(0); };

  return (
    <div className="min-w-0" onBlur={event => { if (!event.currentTarget.contains(event.relatedTarget)) setOpen(false); }}>
      <span className={labelClass}>{label}</span>
      <div className="relative">
        <button
          type="button"
          disabled={disabled}
          aria-label={label}
          aria-expanded={open}
          aria-haspopup="listbox"
          onClick={() => {
            setOpen(current => !current);
            setQuery('');
            setActive(0);
            window.setTimeout(() => searchRef.current?.focus(), 0);
          }}
          className={`${inputClass} flex items-center justify-between gap-2 text-left disabled:cursor-not-allowed disabled:opacity-50`}
        >
          <span className="truncate">{selectedLabel}</span>
          <ChevronDown className="h-4 w-4 shrink-0 text-slate-400" />
        </button>
        {open && !disabled && (
          <div className="absolute left-0 right-0 top-full z-50 mt-1 rounded-xl border border-slate-200 bg-white p-2 shadow-xl dark:border-slate-700 dark:bg-slate-900">
            <div className="relative">
              <Search className="pointer-events-none absolute left-2.5 top-2.5 h-4 w-4 text-slate-400" />
              <input
                ref={searchRef}
                value={query}
                onChange={event => { setQuery(event.target.value); setActive(0); }}
                onKeyDown={event => {
                  if (event.key === 'Escape') {
                    setOpen(false);
                    event.preventDefault();
                  } else if (event.key === 'ArrowDown') {
                    setActive(index => Math.min(index + 1, Math.max(visibleOptions.length - 1, 0)));
                    event.preventDefault();
                  } else if (event.key === 'ArrowUp') {
                    setActive(index => Math.max(index - 1, 0));
                    event.preventDefault();
                  } else if (event.key === 'Enter') {
                    if (visibleOptions[active]) choose(visibleOptions[active].value);
                    event.preventDefault();
                  }
                }}
                className={`${inputClass} pl-8`}
                placeholder={`Tìm ${label.toLocaleLowerCase()}`}
                aria-label={`Tìm ${label}`}
              />
            </div>
            <div role="listbox" aria-label={label} className="mt-2 max-h-56 overflow-y-auto">
              {visibleOptions.map((option, index) => (
                <button
                  key={`${option.value}-${index}`}
                  type="button"
                  role="option"
                  aria-selected={option.value === value}
                  onMouseDown={event => event.preventDefault()}
                  onClick={() => choose(option.value)}
                  className={`block w-full truncate rounded-lg px-3 py-2 text-left text-sm ${
                    index === active || option.value === value
                      ? 'bg-cobalt-50 text-cobalt-800 dark:bg-cobalt-950 dark:text-cobalt-200'
                      : 'text-slate-700 hover:bg-slate-50 dark:text-slate-200 dark:hover:bg-slate-800'
                  }`}
                >
                  {option.label}
                </button>
              ))}
            </div>
            {matches.length === 0 && <p className="px-3 py-3 text-xs text-slate-500">Không tìm thấy lựa chọn.</p>}
            {matches.length > visibleOptions.length && (
              <p className="px-3 pt-2 text-[11px] text-slate-500">Còn {matches.length - visibleOptions.length} mục. Gõ thêm để tìm chính xác.</p>
            )}
          </div>
        )}
      </div>
    </div>
  );
}

/** Empty placeholder displayed when no item is selected in a studio editor. */
export function EmptySelection({ label }: { label: string }) {
  return (
    <div className="flex min-h-72 flex-col items-center justify-center text-center">
      <Boxes className="h-9 w-9 text-slate-300" />
      <p className="mt-3 text-sm font-bold text-slate-500">Hãy thêm {label} để bắt đầu.</p>
    </div>
  );
}

export interface ImportDialogProps {
  title: string;
  description: string;
  value: string;
  onChange: (value: string) => void;
  placeholder: string;
  errors: string[];
  preview: string[];
  mergeSummary: string;
  onClose: () => void;
  onApply: () => void;
  canApply: boolean;
}

/** Modal dialog for bulk importing CSV/TSV/pipe-delimited studio entries. */
export function ImportDialog({
  title,
  description,
  value,
  onChange,
  placeholder,
  errors,
  preview,
  mergeSummary,
  onClose,
  onApply,
  canApply,
}: ImportDialogProps) {
  return (
    <div
      className="fixed inset-0 z-50 flex items-center justify-center bg-slate-950/55 p-4 backdrop-blur-sm"
      role="dialog"
      aria-modal="true"
      aria-label={title}
    >
      <div className="flex max-h-[min(760px,calc(100vh-2rem))] w-full max-w-2xl flex-col overflow-hidden rounded-2xl border border-slate-200 bg-white shadow-2xl dark:border-slate-700 dark:bg-slate-900">
        <div className="flex items-start justify-between gap-4 border-b border-slate-200 p-5 dark:border-slate-800">
          <div>
            <div className="flex items-center gap-2">
              <ClipboardPaste className="h-5 w-5 text-cobalt-600" />
              <h2 className="text-lg font-black">{title}</h2>
            </div>
            <p className="mt-1 max-w-xl text-sm leading-5 text-slate-500">{description}</p>
          </div>
          <button
            type="button"
            onClick={onClose}
            className="rounded-lg p-1.5 text-slate-400 hover:bg-slate-100 dark:hover:bg-slate-800"
            aria-label="Đóng cửa sổ nhập"
          >
            <X className="h-4 w-4" />
          </button>
        </div>
        <div className="min-h-0 space-y-4 overflow-y-auto p-5">
          <label className="block">
            <span className={labelClass}>Dán nội dung CSV / TSV / dấu |</span>
            <textarea
              value={value}
              onChange={event => onChange(event.target.value)}
              rows={9}
              className={`${inputClass} resize-y font-mono text-xs leading-6`}
              placeholder={placeholder}
              autoFocus
            />
            <span className="mt-1.5 block text-[11px] leading-5 text-slate-500">
              Dòng lỗi sẽ được bỏ qua; các dòng hợp lệ sẽ được gộp theo tên và không xoá dữ liệu hiện tại.
            </span>
          </label>
          <div className="rounded-xl border border-cobalt-100 bg-cobalt-50/70 p-3 text-xs text-cobalt-900 dark:border-cobalt-900 dark:bg-cobalt-950/40 dark:text-cobalt-100">
            <p className="font-black">{mergeSummary}</p>
            <p className="mt-1">Kiểm tra preview trước khi thêm vào bản nháp.</p>
          </div>
          {errors.length > 0 && (
            <div className="rounded-xl border border-amber-200 bg-amber-50 p-3 dark:border-amber-900 dark:bg-amber-950/30">
              <div className="flex items-center gap-2 text-xs font-black text-amber-800 dark:text-amber-200">
                <AlertTriangle className="h-4 w-4" />
                {errors.length} dòng cần kiểm tra (sẽ không được nhập)
              </div>
              <ul className="mt-2 max-h-24 space-y-1 overflow-y-auto pl-5 text-[11px] leading-5 text-amber-800 dark:text-amber-200">
                {errors.map(error => <li key={error}>{error}</li>)}
              </ul>
            </div>
          )}
          <div>
            <p className={labelClass}>Preview {preview.length > 0 ? `(${preview.length})` : ''}</p>
            {preview.length === 0 ? (
              <p className="rounded-xl border border-dashed border-slate-200 px-3 py-5 text-center text-xs text-slate-400 dark:border-slate-700">
                Chưa có dòng hợp lệ để preview.
              </p>
            ) : (
              <div className="grid gap-2 sm:grid-cols-2">
                {preview.slice(0, 12).map(item => (
                  <div
                    key={item}
                    className="rounded-lg border border-slate-200 bg-slate-50 px-3 py-2 text-xs font-bold text-slate-700 dark:border-slate-700 dark:bg-slate-950 dark:text-slate-200"
                  >
                    <CheckCircle2 className="mr-1.5 inline h-3.5 w-3.5 text-emerald-500" />
                    {item}
                  </div>
                ))}
              </div>
            )}
            {preview.length > 12 && <p className="mt-1 text-[11px] text-slate-500">+ {preview.length - 12} mục khác</p>}
          </div>
        </div>
        <div className="flex justify-end gap-2 border-t border-slate-200 p-4 dark:border-slate-800">
          <button
            type="button"
            onClick={onClose}
            className="rounded-xl border border-slate-200 px-4 py-2 text-sm font-bold text-slate-600 hover:bg-slate-50 dark:border-slate-700 dark:text-slate-300 dark:hover:bg-slate-800"
          >
            Huỷ
          </button>
          <button
            type="button"
            onClick={onApply}
            disabled={!canApply}
            className="inline-flex items-center gap-2 rounded-xl bg-cobalt-600 px-4 py-2 text-sm font-bold text-white hover:bg-cobalt-700 disabled:cursor-not-allowed disabled:opacity-40"
          >
            <Upload className="h-4 w-4" />Nhập phần hợp lệ
          </button>
        </div>
      </div>
    </div>
  );
}
