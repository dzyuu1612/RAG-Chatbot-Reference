import React, { useEffect, useId } from 'react';
import { X } from 'lucide-react';
import { CustomerEmbedAndApiPanel, type CustomerEmbedAndApiPanelProps } from './CustomerEmbedAndApiPanel';

export interface CustomerEmbedAndApiModalProps extends CustomerEmbedAndApiPanelProps {
  onClose: () => void;
}

export const CustomerEmbedAndApiModal: React.FC<CustomerEmbedAndApiModalProps> = ({
  onClose,
  ...panelProps
}) => {
  const titleId = useId();

  useEffect(() => {
    const handleKey = (event: KeyboardEvent) => {
      if (event.key === 'Escape') onClose();
    };
    window.addEventListener('keydown', handleKey);
    return () => window.removeEventListener('keydown', handleKey);
  }, [onClose]);

  return (
    <div
      className="fixed inset-0 z-50 flex items-center justify-center bg-slate-950/55 p-4 backdrop-blur-xs"
      role="dialog"
      aria-modal="true"
      aria-labelledby={titleId}
      onClick={event => {
        if (event.target === event.currentTarget) onClose();
      }}
    >
      <div className="max-h-[92dvh] w-full max-w-5xl overflow-y-auto rounded-2xl border border-slate-200 bg-canvas-light p-6 text-slate-900 shadow-2xl dark:border-slate-700 dark:bg-canvas-dark dark:text-slate-100">
        <div className="mb-5 flex items-center justify-between border-b border-slate-200/80 pb-4 dark:border-slate-800">
          <h2 id={titleId} className="text-lg font-bold">
            Nhúng Website & Tích hợp API Hệ thống ngoài
          </h2>
          <button
            type="button"
            onClick={onClose}
            aria-label="Đóng cửa sổ tích hợp"
            className="rounded-lg p-1.5 text-slate-500 hover:bg-slate-100 dark:hover:bg-slate-800"
          >
            <X className="h-5 w-5" />
          </button>
        </div>
        <CustomerEmbedAndApiPanel {...panelProps} />
      </div>
    </div>
  );
};
