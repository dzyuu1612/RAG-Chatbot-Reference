import React from 'react';
import { Plus, Search, Trash2 } from 'lucide-react';
import type { StudioEntity } from '../../models/api/blueAiApi';
import { mergeEntityImports, parseEntityImport, splitCommaDraft } from '../../models/studio/studioDrafts';
import { EditorLayout, EmptySelection, ImportDialog, inputClass, labelClass } from './StudioPrimitives';

export interface EntitiesEditorProps {
  entities: StudioEntity[];
  onChange: (value: StudioEntity[]) => void;
}

/** Editor panel for managing studio entities, canonical values, and synonyms. */
export function EntitiesEditor({ entities, onChange }: EntitiesEditorProps) {
  const [selected, setSelected] = React.useState(0);
  const [isImportOpen, setIsImportOpen] = React.useState(false);
  const [importText, setImportText] = React.useState('');
  const [valueSearch, setValueSearch] = React.useState('');
  const [valuePage, setValuePage] = React.useState(0);

  React.useEffect(() => {
    if (selected >= entities.length) setSelected(Math.max(0, entities.length - 1));
  }, [entities.length, selected]);

  const current = entities[selected];
  const matchingValues = (current?.values || [])
    .map((value, index) => ({ value, index }))
    .filter(({ value }) => `${value.value} ${value.synonyms.join(' ')}`.toLocaleLowerCase().includes(valueSearch.trim().toLocaleLowerCase()));
  const pageSize = 20;
  const pageCount = Math.max(1, Math.ceil(matchingValues.length / pageSize));
  const currentPage = Math.min(valuePage, pageCount - 1);
  const visibleValues = matchingValues.slice(currentPage * pageSize, (currentPage + 1) * pageSize);

  const update = (patch: Partial<StudioEntity>) =>
    onChange(entities.map((entity, index) => (index === selected ? { ...entity, ...patch } : entity)));

  const add = () => {
    onChange([...entities, { name: `entity_${entities.length + 1}`, description: '', values: [{ value: 'Giá trị', synonyms: [] }] }]);
    setSelected(entities.length);
    setValueSearch('');
    setValuePage(0);
  };

  const remove = () => {
    if (!current || !window.confirm(`Xoá entity “${current.name}”? Từ điển giá trị của entity này sẽ bị xoá khỏi bản nháp.`)) return;
    onChange(entities.filter((_, index) => index !== selected));
  };

  const parsedImport = React.useMemo(() => parseEntityImport(importText), [importText]);
  const importPreview = React.useMemo(() => mergeEntityImports(entities, parsedImport.items), [entities, parsedImport.items]);

  const applyImport = () => {
    if (parsedImport.items.length === 0) return;
    const merged = mergeEntityImports(entities, parsedImport.items);
    onChange(merged.items);
    const selectedName = parsedImport.items[0]?.name.toLocaleLowerCase();
    const importedIndex = merged.items.findIndex(item => item.name.toLocaleLowerCase() === selectedName);
    if (importedIndex >= 0) setSelected(importedIndex);
    setImportText('');
    setIsImportOpen(false);
  };

  return (
    <EditorLayout
      title="Entities"
      description="Chuẩn hoá từ khoá nghiệp vụ thành giá trị chính tắc; synonym giúp nhận diện cách gọi địa phương hoặc tên viết tắt."
      items={entities.map(entity => ({ title: `@${entity.name}`, subtitle: `${entity.values.length} giá trị` }))}
      selected={selected}
      onSelect={index => { setSelected(index); setValueSearch(''); setValuePage(0); }}
      onAdd={add}
      addLabel="Thêm entity"
      onImport={() => setIsImportOpen(true)}
      importLabel="Nhập từ điển"
    >
      {current ? (
        <div className="space-y-5">
          <div className="flex items-start justify-between gap-3">
            <div>
              <p className="text-[10px] font-bold uppercase tracking-[0.18em] text-cyan-600">Entity đang chọn</p>
              <h2 className="mt-1 text-xl font-black">@{current.name}</h2>
            </div>
            <button
              type="button"
              onClick={remove}
              className="rounded-xl p-2 text-slate-400 hover:bg-rose-50 hover:text-rose-600 dark:hover:bg-rose-950/40"
              aria-label="Xoá entity"
            >
              <Trash2 className="h-4 w-4" />
            </button>
          </div>
          <div className="grid gap-4 md:grid-cols-2">
            <label>
              <span className={labelClass}>Tên entity</span>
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
          <div>
            <div className="mb-2 flex items-center justify-between">
              <span className={labelClass}>Từ điển giá trị và từ đồng nghĩa · {current.values.length}</span>
              <button
                type="button"
                onClick={() => {
                  update({ values: [...current.values, { value: 'Giá trị mới', synonyms: [] }] });
                  setValueSearch('');
                  setValuePage(Math.floor(current.values.length / pageSize));
                }}
                className="inline-flex items-center gap-1 text-xs font-bold text-cobalt-600"
              >
                <Plus className="h-3.5 w-3.5" />Thêm giá trị
              </button>
            </div>
            <label className="relative mb-3 block">
              <Search className="pointer-events-none absolute left-3 top-2.5 h-4 w-4 text-slate-400" />
              <input
                value={valueSearch}
                onChange={event => { setValueSearch(event.target.value); setValuePage(0); }}
                className={`${inputClass} pl-9`}
                placeholder="Tìm giá trị hoặc từ đồng nghĩa"
                aria-label="Tìm giá trị entity"
              />
            </label>
            <p className="mb-2 text-xs text-slate-500" aria-live="polite">Hiển thị {matchingValues.length} / {current.values.length} giá trị</p>
            <div className="space-y-2">
              {visibleValues.map(({ value: entityValue, index: valueIndex }) => (
                <div
                  key={valueIndex}
                  className="grid gap-2 rounded-xl border border-slate-200 bg-slate-50 p-3 dark:border-slate-700 dark:bg-slate-950 md:grid-cols-[0.8fr_1.5fr_auto]"
                >
                  <input
                    value={entityValue.value}
                    onChange={event => update({
                      values: current.values.map((value, index) => (index === valueIndex ? { ...value, value: event.target.value } : value)),
                    })}
                    className={inputClass}
                    aria-label={`Giá trị entity ${valueIndex + 1}`}
                  />
                  <input
                    value={entityValue.synonyms.join(', ')}
                    onChange={event => update({
                      values: current.values.map((value, index) => (index === valueIndex ? { ...value, synonyms: splitCommaDraft(event.target.value) } : value)),
                    })}
                    className={inputClass}
                    placeholder="Từ đồng nghĩa, cách viết tắt"
                    aria-label={`Từ đồng nghĩa ${valueIndex + 1}`}
                  />
                  <button
                    type="button"
                    disabled={current.values.length === 1}
                    onClick={() => update({ values: current.values.filter((_, index) => index !== valueIndex) })}
                    className="rounded-lg p-2 text-slate-400 hover:text-rose-600 disabled:opacity-30"
                    aria-label={`Xoá giá trị ${valueIndex + 1}`}
                  >
                    <Trash2 className="h-4 w-4" />
                  </button>
                </div>
              ))}
            </div>
            {matchingValues.length === 0 && (
              <p className="rounded-xl border border-dashed border-slate-200 px-3 py-6 text-center text-sm text-slate-500">
                Không tìm thấy giá trị phù hợp.
              </p>
            )}
            {pageCount > 1 && (
              <div className="mt-3 flex items-center justify-between gap-3 text-xs text-slate-500">
                <span>Trang {currentPage + 1} / {pageCount}</span>
                <div className="flex gap-2">
                  <button
                    type="button"
                    disabled={valuePage === 0}
                    onClick={() => setValuePage(page => page - 1)}
                    className="rounded-lg border border-slate-200 px-3 py-1.5 disabled:opacity-40 dark:border-slate-700"
                  >
                    Trước
                  </button>
                  <button
                    type="button"
                    disabled={valuePage >= pageCount - 1}
                    onClick={() => setValuePage(page => page + 1)}
                    className="rounded-lg border border-slate-200 px-3 py-1.5 disabled:opacity-40 dark:border-slate-700"
                  >
                    Sau
                  </button>
                </div>
              </div>
            )}
          </div>
        </div>
      ) : (
        <EmptySelection label="entity" />
      )}
      {isImportOpen && (
        <ImportDialog
          title="Nhập từ điển cho entities"
          description="Mỗi dòng gồm entity, giá trị chính tắc và các từ đồng nghĩa. Các dòng trùng entity/value sẽ được gộp, dữ liệu cũ vẫn giữ nguyên."
          value={importText}
          onChange={setImportText}
          placeholder={'entity,value,synonym1,synonym2\ncity,Hồ Chí Minh,TP HCM,Sài Gòn\ncity,Hà Nội,Thủ đô\n\nHoặc dùng dấu | / tab để tách cột.'}
          errors={parsedImport.errors}
          preview={parsedImport.items.map(item => `@${item.name} · ${item.values.length} giá trị`)}
          mergeSummary={`Sẽ thêm ${importPreview.added} entity mới, gộp vào ${importPreview.merged} entity hiện có.`}
          onClose={() => { setIsImportOpen(false); setImportText(''); }}
          onApply={applyImport}
          canApply={parsedImport.items.length > 0}
        />
      )}
    </EditorLayout>
  );
}
