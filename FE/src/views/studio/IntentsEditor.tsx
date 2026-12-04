import React from 'react';
import { Trash2 } from 'lucide-react';
import type { StudioIntent } from '../../models/api/blueAiApi';
import { compactDraftEntries, mergeIntentImports, parseIntentImport, splitMultilineDraft } from '../../models/studio/studioDrafts';
import { EditorLayout, EmptySelection, ImportDialog, inputClass, labelClass } from './StudioPrimitives';

export interface IntentsEditorProps {
  intents: StudioIntent[];
  onChange: (value: StudioIntent[]) => void;
}

/** Editor panel for managing studio intents and their sample user utterances. */
export function IntentsEditor({ intents, onChange }: IntentsEditorProps) {
  const [selected, setSelected] = React.useState(0);
  const [isImportOpen, setIsImportOpen] = React.useState(false);
  const [importText, setImportText] = React.useState('');

  React.useEffect(() => {
    if (selected >= intents.length) setSelected(Math.max(0, intents.length - 1));
  }, [intents.length, selected]);

  const current = intents[selected];
  const update = (patch: Partial<StudioIntent>) =>
    onChange(intents.map((intent, index) => (index === selected ? { ...intent, ...patch } : intent)));

  const add = () => {
    onChange([...intents, { name: `intent_${intents.length + 1}`, description: '', examples: ['Ví dụ câu hỏi'] }]);
    setSelected(intents.length);
  };

  const remove = () => {
    if (!current || !window.confirm(`Xoá intent “${current.name}”? Các câu mẫu trong intent này sẽ bị xoá khỏi bản nháp.`)) return;
    onChange(intents.filter((_, index) => index !== selected));
  };

  const parsedImport = React.useMemo(() => parseIntentImport(importText), [importText]);
  const importPreview = React.useMemo(() => mergeIntentImports(intents, parsedImport.items), [intents, parsedImport.items]);

  const applyImport = () => {
    if (parsedImport.items.length === 0) return;
    const merged = mergeIntentImports(intents, parsedImport.items);
    onChange(merged.items);
    const selectedName = parsedImport.items[0]?.name.toLocaleLowerCase();
    const importedIndex = merged.items.findIndex(item => item.name.toLocaleLowerCase() === selectedName);
    if (importedIndex >= 0) setSelected(importedIndex);
    setImportText('');
    setIsImportOpen(false);
  };

  return (
    <EditorLayout
      title="Intents"
      description="Nhóm các cách diễn đạt có cùng mục đích của người dùng. Nên có ít nhất 5 ví dụ đa dạng cho mỗi intent."
      items={intents.map(intent => ({
        title: `#${intent.name}`,
        subtitle: `${compactDraftEntries(intent.examples).length} câu mẫu`,
      }))}
      selected={selected}
      onSelect={setSelected}
      onAdd={add}
      addLabel="Thêm intent"
      onImport={() => setIsImportOpen(true)}
      importLabel="Nhập mẫu câu"
    >
      {current ? (
        <div className="space-y-5">
          <div className="flex items-start justify-between gap-3">
            <div>
              <p className="text-[10px] font-bold uppercase tracking-[0.18em] text-cobalt-600">Intent đang chọn</p>
              <h2 className="mt-1 text-xl font-black">#{current.name}</h2>
            </div>
            <button
              type="button"
              onClick={remove}
              className="rounded-xl p-2 text-slate-400 hover:bg-rose-50 hover:text-rose-600 dark:hover:bg-rose-950/40"
              aria-label="Xoá intent"
            >
              <Trash2 className="h-4 w-4" />
            </button>
          </div>
          <div className="grid gap-4 md:grid-cols-2">
            <label>
              <span className={labelClass}>Tên intent</span>
              <input
                value={current.name}
                onChange={event => update({ name: event.target.value.replace(/\s+/g, '_') })}
                className={inputClass}
              />
            </label>
            <label>
              <span className={labelClass}>Mô tả</span>
              <input
                value={current.description || ''}
                onChange={event => update({ description: event.target.value })}
                className={inputClass}
              />
            </label>
          </div>
          <label className="block">
            <span className={labelClass}>Câu người dùng mẫu — mỗi dòng một câu</span>
            <textarea
              value={current.examples.join('\n')}
              onChange={event => update({ examples: splitMultilineDraft(event.target.value) })}
              rows={12}
              className={`${inputClass} resize-y font-medium leading-7`}
              placeholder={'Xin chào\nChào BlueAI\nBạn có thể giúp gì?'}
            />
          </label>
        </div>
      ) : (
        <EmptySelection label="intent" />
      )}
      {isImportOpen && (
        <ImportDialog
          title="Nhập mẫu câu cho intents"
          description="Mỗi dòng là một intent và một hoặc nhiều câu mẫu. Hệ thống sẽ gộp theo tên, không xoá dữ liệu đang có."
          value={importText}
          onChange={setImportText}
          placeholder={'intent,example\ngreeting,"Xin chào, BlueAI"\ngreeting,Hello\n\nHoặc dùng dấu | / tab để tách cột.'}
          errors={parsedImport.errors}
          preview={parsedImport.items.map(item => `#${item.name} · ${item.examples.length} câu mẫu`)}
          mergeSummary={`Sẽ thêm ${importPreview.added} intent mới, gộp vào ${importPreview.merged} intent hiện có.`}
          onClose={() => { setIsImportOpen(false); setImportText(''); }}
          onApply={applyImport}
          canApply={parsedImport.items.length > 0}
        />
      )}
    </EditorLayout>
  );
}
