import React from 'react';
import {
  ArrowDown,
  ArrowUp,
  CheckCircle2,
  ChevronDown,
  ChevronRight,
  CircleDot,
  CopyPlus,
  FlaskConical,
  FolderPlus,
  GitBranch,
  MoreVertical,
  MoveRight,
  Plus,
  Search,
  Trash2,
  X,
} from 'lucide-react';
import type { StudioDialogNode, StudioEntity, StudioIntent } from '../../models/api/blueAiApi';
import { analyzeDialogNodes } from '../../models/studio/dialogValidation';
import {
  deleteDialogNode,
  planDialogInsertion,
  renameDialogNode,
  summarizeDialogStep,
  uniqueDialogName,
} from '../../models/studio/dialogNodeOperations';
import { DialogNodeNameField } from './DialogNodeNameField';
import { DialogContextPolicy, DialogValidationNotice } from './DialogContextPolicy';
import { DialogPriorityHelp } from './DialogPriorityHelp';
import { DialogTranslationsEditor } from './DialogTranslationsEditor';
import { buildDialogTree, collectDialogDescendants, dialogNodeSubtitle } from '../../models/studio/dialogTreeUtils';
import { EmptySelection, inputClass, labelClass, SearchableSelect } from './StudioPrimitives';

export interface RouteComposerDraft {
  routeName: string;
  matchIntent: string;
  parentNode: string;
  destinationMode: 'new' | 'existing';
  destinationName: string;
  destinationNode: string;
  destinationResponse: string;
}

/** Modal composer that creates a ROUTE node paired with a new or existing target step. */
export function RouteComposer({
  nodes,
  intents,
  defaultParent,
  onClose,
  onCreate,
}: {
  nodes: StudioDialogNode[];
  intents: StudioIntent[];
  defaultParent: string;
  onClose: () => void;
  onCreate: (draft: RouteComposerDraft) => void;
}) {
  const [draft, setDraft] = React.useState<RouteComposerDraft>({
    routeName: 'Nhánh mới',
    matchIntent: intents[0]?.name || '',
    parentNode: defaultParent,
    destinationMode: 'new',
    destinationName: 'Bước tiếp theo',
    destinationNode: nodes.find(node => node.type !== 'WELCOME')?.name || '',
    destinationResponse: 'Nội dung phản hồi',
  });
  const [error, setError] = React.useState('');
  const availableParents = nodes.filter(node => node.type === 'FOLDER');
  const availableTargets = nodes.filter(node => node.type !== 'WELCOME');
  const update = (patch: Partial<RouteComposerDraft>) => setDraft(current => ({ ...current, ...patch }));

  const submit = (event: React.FormEvent) => {
    event.preventDefault();
    if (!draft.routeName.trim()) { setError('Route cần có tên để dễ tìm trong cây Dialog.'); return; }
    if (!draft.matchIntent) { setError('Hãy chọn intent để route biết khi nào được kích hoạt.'); return; }
    if (draft.destinationMode === 'new' && !draft.destinationName.trim()) { setError('Hãy đặt tên cho bước đích mới.'); return; }
    if (draft.destinationMode === 'new' && !draft.destinationResponse.trim()) { setError('Bước đích cần có lời đáp trước khi chờ người dùng.'); return; }
    if (draft.destinationMode === 'existing' && !availableTargets.some(node => node.name === draft.destinationNode)) {
      setError('Hãy chọn một bước đích có sẵn.');
      return;
    }
    onCreate(draft);
  };

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-slate-950/55 p-4 backdrop-blur-sm" role="dialog" aria-modal="true" aria-label="Tạo nhánh và bước đích">
      <form onSubmit={submit} className="max-h-[min(760px,calc(100vh-2rem))] w-full max-w-2xl overflow-y-auto rounded-2xl border border-slate-200 bg-white p-6 shadow-2xl dark:border-slate-700 dark:bg-slate-900">
        <div className="flex items-start justify-between gap-4">
          <div>
            <p className="text-[10px] font-bold uppercase tracking-[0.18em] text-cobalt-600">Liên kết hội thoại</p>
            <h2 className="mt-1 text-xl font-black">Tạo nhánh và bước trả lời cùng lúc</h2>
            <p className="mt-1 text-sm leading-5 text-slate-500">
              Khi khách có mục đích đã chọn, nhánh sẽ chuyển ngay đến bước đích. Chọn bước có sẵn hoặc tạo bước trả lời mới.
            </p>
          </div>
          <button
            type="button"
            onClick={onClose}
            className="rounded-lg p-1.5 text-slate-400 hover:bg-slate-100 dark:hover:bg-slate-800"
            aria-label="Đóng trình liên kết hội thoại"
          >
            <X className="h-4 w-4" />
          </button>
        </div>
        <div className="mt-5 grid gap-4 md:grid-cols-2">
          <label>
            <span className={labelClass}>Tên nhánh</span>
            <input
              maxLength={120}
              value={draft.routeName}
              onChange={event => update({ routeName: event.target.value })}
              className={inputClass}
              autoFocus
              placeholder="Ví dụ: Hỏi giá cước"
            />
          </label>
          <SearchableSelect
            label="Khách muốn làm gì (intent)"
            value={draft.matchIntent}
            onChange={matchIntent => update({ matchIntent })}
            emptyLabel="Chọn mục đích"
            options={intents.map(intent => ({ value: intent.name, label: `#${intent.name}` }))}
          />
          <SearchableSelect
            label="Bước cha"
            value={draft.parentNode}
            onChange={parentNode => update({ parentNode })}
            emptyLabel="Cấp gốc"
            options={availableParents.map(node => ({ value: node.name, label: node.name }))}
          />
        </div>
        <div className="mt-5 rounded-2xl border border-cobalt-100 bg-cobalt-50/60 p-4 dark:border-cobalt-900 dark:bg-cobalt-950/30">
          <p className="text-xs font-black text-cobalt-800 dark:text-cobalt-200">Bước tiếp theo khi mục đích khớp</p>
          <div className="mt-3 grid grid-cols-2 gap-2">
            <button
              type="button"
              onClick={() => update({ destinationMode: 'new' })}
              className={`rounded-xl border px-3 py-2 text-xs font-bold ${
                draft.destinationMode === 'new'
                  ? 'border-cobalt-500 bg-white text-cobalt-700 shadow-sm dark:bg-slate-900 dark:text-cobalt-200'
                  : 'border-transparent text-slate-500 hover:bg-white/60'
              }`}
            >
              Tạo bước mới
            </button>
            <button
              type="button"
              onClick={() => update({ destinationMode: 'existing' })}
              className={`rounded-xl border px-3 py-2 text-xs font-bold ${
                draft.destinationMode === 'existing'
                  ? 'border-cobalt-500 bg-white text-cobalt-700 shadow-sm dark:bg-slate-900 dark:text-cobalt-200'
                  : 'border-transparent text-slate-500 hover:bg-white/60'
              }`}
            >
              Chọn bước có sẵn
            </button>
          </div>
          {draft.destinationMode === 'new' ? (
            <div className="mt-3 grid gap-3 md:grid-cols-2">
              <label>
                <span className={labelClass}>Tên bước đích</span>
                <input
                  maxLength={120}
                  value={draft.destinationName}
                  onChange={event => update({ destinationName: event.target.value })}
                  className={inputClass}
                  placeholder="Ví dụ: Trả lời giá cước"
                />
              </label>
              <label>
                <span className={labelClass}>Nội dung trả lời</span>
                <textarea
                  maxLength={4000}
                  value={draft.destinationResponse}
                  onChange={event => update({ destinationResponse: event.target.value })}
                  rows={2}
                  className={`${inputClass} resize-y`}
                  placeholder="Nội dung BlueAI trả lời"
                />
              </label>
            </div>
          ) : (
            <div className="mt-3">
              <SearchableSelect
                label="Bước đích có sẵn"
                value={draft.destinationNode}
                onChange={destinationNode => update({ destinationNode })}
                emptyLabel="Chọn bước đích"
                options={availableTargets.map(node => ({ value: node.name, label: `${node.name} · ${node.type}` }))}
              />
            </div>
          )}
          <p className="mt-3 text-[11px] leading-5 text-cobalt-800 dark:text-cobalt-200">
            <GitBranch className="mr-1 inline h-3.5 w-3.5" />
            Kết quả: <strong>{draft.routeName || 'Route mới'}</strong> sẽ chuyển thẳng đến{' '}
            <strong>{draft.destinationMode === 'new' ? draft.destinationName || 'bước mới' : draft.destinationNode || 'bước đã chọn'}</strong>.
          </p>
        </div>
        {error && (
          <p className="mt-4 rounded-xl border border-rose-200 bg-rose-50 px-3 py-2 text-xs font-bold text-rose-700 dark:border-rose-900 dark:bg-rose-950/40 dark:text-rose-300">
            {error}
          </p>
        )}
        <div className="mt-6 flex justify-end gap-2">
          <button
            type="button"
            onClick={onClose}
            className="rounded-xl border border-slate-200 px-4 py-2 text-sm font-bold text-slate-600 dark:border-slate-700 dark:text-slate-300"
          >
            Huỷ
          </button>
          <button
            type="submit"
            className="inline-flex items-center gap-2 rounded-xl bg-cobalt-600 px-4 py-2 text-sm font-bold text-white hover:bg-cobalt-700"
          >
            <CheckCircle2 className="h-4 w-4" />Tạo và liên kết nhánh
          </button>
        </div>
      </form>
    </div>
  );
}

/** Action button rendered inside a dialog node's overflow menu. */
export function DialogMenuButton({
  icon: Icon,
  label,
  onClick,
  disabled = false,
  danger = false,
}: {
  icon: React.ComponentType<{ className?: string }>;
  label: string;
  onClick: () => void;
  disabled?: boolean;
  danger?: boolean;
}) {
  return (
    <button
      type="button"
      onClick={onClick}
      disabled={disabled}
      className={`flex w-full items-center gap-2 rounded-lg px-3 py-2 text-left text-xs font-bold disabled:cursor-not-allowed disabled:opacity-35 ${
        danger
          ? 'text-rose-600 hover:bg-rose-50 dark:hover:bg-rose-950/40'
          : 'text-slate-700 hover:bg-slate-100 dark:text-slate-200 dark:hover:bg-slate-800'
      }`}
    >
      <Icon className="h-3.5 w-3.5" />
      {label}
    </button>
  );
}

export interface DialogEditorProps {
  nodes: StudioDialogNode[];
  intents: StudioIntent[];
  entities: StudioEntity[];
  onChange: (value: StudioDialogNode[]) => void;
  onPreview: () => void;
}

/** Tree + inspector editor for building dialog flows, conditions, and responses. */
export function DialogEditor({ nodes, intents, entities, onChange, onPreview }: DialogEditorProps) {
  const [selected, setSelected] = React.useState(0);
  const [nodeSearch, setNodeSearch] = React.useState('');
  const [collapsed, setCollapsed] = React.useState<Set<string>>(() => new Set());
  const [isBranchFormOpen, setIsBranchFormOpen] = React.useState(false);
  const [branchEntity, setBranchEntity] = React.useState('');
  const [branchValue, setBranchValue] = React.useState('');
  const [branchResponse, setBranchResponse] = React.useState('');
  const [branchError, setBranchError] = React.useState('');
  const [branchSearch, setBranchSearch] = React.useState('');
  const [branchPage, setBranchPage] = React.useState(0);
  const [openMenu, setOpenMenu] = React.useState<number | null>(null);
  const [isMoveOpen, setIsMoveOpen] = React.useState(false);
  const [isRouteComposerOpen, setIsRouteComposerOpen] = React.useState(false);
  const [moveParent, setMoveParent] = React.useState('');
  const [inspectorTab, setInspectorTab] = React.useState<'condition' | 'response' | 'flow'>('condition');

  React.useEffect(() => {
    if (selected >= nodes.length) setSelected(Math.max(0, nodes.length - 1));
  }, [nodes.length, selected]);

  React.useEffect(() => {
    setBranchSearch('');
    setBranchPage(0);
    setIsBranchFormOpen(false);
    setInspectorTab(nodes[selected]?.type === 'ROUTE' ? 'condition' : 'response');
  }, [selected]);

  const current = nodes[selected];
  const update = (patch: Partial<StudioDialogNode>) =>
    onChange(nodes.map((node, index) => (index === selected ? { ...node, ...patch } : node)));
  const updateAt = (index: number, patch: Partial<StudioDialogNode>) =>
    onChange(nodes.map((node, nodeIndex) => (nodeIndex === index ? { ...node, ...patch } : node)));
  const makeName = (base: string) => uniqueDialogName(nodes.map(node => node.name), base);

  const makeNode = (type: StudioDialogNode['type'], parentNode = ''): StudioDialogNode => ({
    name: makeName(type === 'FOLDER' ? 'Nhóm hội thoại' : 'Nhánh mới'),
    type,
    parentNode,
    matchIntent: type === 'ROUTE' ? nodes.find(node => node.name === parentNode)?.matchIntent || intents[0]?.name || '' : '',
    matchEntityName: '',
    matchEntityValue: '',
    requiredEntityName: '',
    responseText: type === 'FOLDER' ? '' : 'Nội dung phản hồi',
    missingEntityPrompt: '',
    nextStep: type === 'FOLDER' ? 'SKIP_USER_INPUT' : 'WAIT_FOR_REPLY',
    jumpToNode: '',
    irrelevantResponseText: '',
    contextReusePolicy: 'NONE',
    priority: Math.max(0, ...nodes.map(node => node.priority)) + 10,
  });

  const acceptInsertion = (value: StudioDialogNode[], additions: StudioDialogNode[], beforeName?: string) => {
    const plan = planDialogInsertion(value, additions, beforeName);
    if (
      plan.requiresRenumber
      && !window.confirm('Không còn khoảng số ưu tiên ở vị trí này. Đánh lại ưu tiên để chèn bước, giữ nguyên thứ tự chạy tương đối của các bước hiện có?')
    ) {
      return undefined;
    }
    return plan.nodes;
  };

  const insertNode = (node: StudioDialogNode, index = nodes.length) => {
    const next = acceptInsertion(nodes, [node], nodes[index]?.name);
    if (!next) return;
    onChange(next);
    setSelected(next.findIndex(item => item.name === node.name));
    setNodeSearch('');
    setOpenMenu(null);
  };

  const add = (type: StudioDialogNode['type'] = 'ROUTE', parentNode = '') => {
    const fallbackIndex = nodes.findIndex(node => node.type === 'FALLBACK');
    const insertAt = !parentNode && fallbackIndex >= 0 ? fallbackIndex : nodes.length;
    insertNode(makeNode(type, parentNode), insertAt);
  };

  const rename = (name: string) => {
    if (!current) return;
    onChange(renameDialogNode(nodes, selected, name));
  };

  const remove = () => {
    if (!current || current.type === 'WELCOME' || current.type === 'FALLBACK') return;
    const children = nodes.filter(node => node.parentNode?.trim().toLocaleLowerCase() === current.name.trim().toLocaleLowerCase()).length;
    const incoming = nodes.filter(node => node.jumpToNode?.trim().toLocaleLowerCase() === current.name.trim().toLocaleLowerCase()).length;
    if (
      !window.confirm(
        `Xoá bước “${current.name}”? ${children} bước con được chuyển lên cấp cha; ${incoming} liên kết đến bước này sẽ chuyển sang chờ người dùng. Hãy kiểm tra lại lời đáp.`,
      )
    ) {
      return;
    }
    onChange(deleteDialogNode(nodes, current.name));
    setSelected(Math.max(0, selected - 1));
    setOpenMenu(null);
  };

  const addRelative = (offset: 0 | 1) => {
    if (!current) return;
    const anchor = offset === 0
      ? current
      : [...nodes].sort((a, b) => a.priority - b.priority).find(node => node.priority > current.priority);
    insertNode(makeNode('ROUTE', current.parentNode || ''), anchor ? nodes.indexOf(anchor) : nodes.length);
  };

  const createRouteFlow = (draft: RouteComposerDraft) => {
    const routeName = makeName(draft.routeName.trim() || 'Nhánh mới');
    let destinationName = draft.destinationMode === 'new'
      ? draft.destinationName.trim() || 'Bước tiếp theo'
      : draft.destinationNode;
    if (draft.destinationMode === 'new') {
      destinationName = uniqueDialogName([...nodes.map(node => node.name), routeName], destinationName);
    }
    if (!destinationName) return;
    const route: StudioDialogNode = {
      ...makeNode('ROUTE', draft.parentNode),
      name: routeName,
      matchIntent: draft.matchIntent,
      nextStep: 'JUMP_TO',
      jumpToNode: destinationName,
      responseText: '',
    };
    const additions = [route];
    const fallbackIndex = nodes.findIndex(node => node.type === 'FALLBACK');
    const insertAt = !draft.parentNode && fallbackIndex >= 0 ? fallbackIndex : nodes.length;
    if (draft.destinationMode === 'new') {
      additions.push({
        ...makeNode('ROUTE', draft.parentNode),
        name: destinationName,
        // A ROUTE node must always reference an intent for backend validation;
        // the jump still reaches it directly, so this does not add a second match.
        matchIntent: draft.matchIntent,
        responseText: draft.destinationResponse.trim() || 'Nội dung phản hồi',
        nextStep: 'WAIT_FOR_REPLY',
      });
    }
    const next = acceptInsertion(nodes, additions, nodes[insertAt]?.name);
    if (!next) return;
    onChange(next);
    setSelected(next.findIndex(item => item.name === routeName));
    setNodeSearch('');
    setIsRouteComposerOpen(false);
  };

  const duplicate = () => {
    if (!current || current.type === 'WELCOME' || current.type === 'FALLBACK') return;
    const anchor = [...nodes].sort((a, b) => a.priority - b.priority).find(node => node.priority > current.priority);
    insertNode({ ...current, name: makeName(`${current.name} bản sao`) }, anchor ? nodes.indexOf(anchor) : nodes.length);
  };

  const responseBranches = current?.type === 'ROUTE'
    ? nodes
      .map((node, index) => ({ node, index }))
      .filter(({ node }) =>
        current.nextStep === 'SKIP_USER_INPUT'
        && node.parentNode === current.name
        && node.type === 'ROUTE'
        && node.matchIntent === current.matchIntent
        && Boolean(node.matchEntityName && node.matchEntityValue))
      .sort((left, right) => left.node.priority - right.node.priority)
    : [];

  const filteredResponseBranches = responseBranches.filter(({ node }) =>
    `${node.matchEntityName} ${node.matchEntityValue} ${node.responseText}`.toLocaleLowerCase().includes(branchSearch.trim().toLocaleLowerCase()));
  const branchPageCount = Math.max(1, Math.ceil(filteredResponseBranches.length / 8));
  const currentBranchPage = Math.min(branchPage, branchPageCount - 1);
  const visibleResponseBranches = filteredResponseBranches.slice(currentBranchPage * 8, (currentBranchPage + 1) * 8);

  const addResponseBranch = () => {
    if (!current || current.type !== 'ROUTE' || !current.matchIntent) {
      setBranchError('Chọn intent cho node này trước khi thêm phản hồi theo entity.');
      return;
    }
    if (!branchEntity || !branchValue || !branchResponse.trim()) {
      setBranchError('Chọn entity, giá trị và nhập nội dung trả lời.');
      return;
    }
    if (current.matchEntityName && branchEntity !== current.matchEntityName) {
      setBranchError(`Node này chỉ nhận diện @${current.matchEntityName}. Hãy chọn cùng entity cho phản hồi.`);
      return;
    }
    if (current.matchEntityValue && branchValue !== current.matchEntityValue) {
      setBranchError('Node đang lọc một giá trị entity cụ thể. Xoá điều kiện giá trị ở node cha để thêm nhiều phản hồi.');
      return;
    }
    if (nodes.some(node =>
      node.parentNode === current.name
      && node.matchIntent === current.matchIntent
      && node.matchEntityName === branchEntity
      && node.matchEntityValue === branchValue)) {
      setBranchError('Giá trị entity này đã có phản hồi trong node.');
      return;
    }
    const branch: StudioDialogNode = {
      ...makeNode('ROUTE', current.name),
      name: makeName(`${current.name} · ${branchValue}`),
      matchIntent: current.matchIntent,
      matchEntityName: branchEntity,
      matchEntityValue: branchValue,
      responseText: branchResponse.trim(),
    };
    const next = [...nodes];
    const catchAll = [...next]
      .sort((a, b) => a.priority - b.priority)
      .find(node => node.parentNode === current.name && node.type === 'ROUTE' && !node.matchEntityName);
    const parentIndex = next.findIndex(node => node === current);
    next[parentIndex] = {
      ...next[parentIndex],
      nextStep: 'SKIP_USER_INPUT',
      jumpToNode: '',
      responseText: current.responseText === 'Nội dung phản hồi' ? '' : current.responseText,
    };
    const inserted = acceptInsertion(next, [branch], catchAll?.name);
    if (!inserted) return;
    onChange(inserted);
    setSelected(inserted.findIndex(node => node.name === current.name));
    setCollapsed(previous => { const result = new Set(previous); result.delete(current.name); return result; });
    setIsBranchFormOpen(false);
    setBranchSearch('');
    setBranchPage(0);
    setBranchResponse('');
    setBranchError('');
  };

  const removeResponseBranch = (index: number) => {
    const branch = nodes[index];
    if (!window.confirm(`Xoá phản hồi cho @${branch.matchEntityName}:${branch.matchEntityValue}?`)) return;
    onChange(deleteDialogNode(nodes, branch.name));
    if (index < selected) setSelected(selected - 1);
  };

  const changeIntent = (matchIntent: string) => {
    if (!current) return;
    onChange(nodes.map((node, index) =>
      index === selected || (node.parentNode === current.name && node.matchIntent === current.matchIntent)
        ? { ...node, matchIntent }
        : node));
  };

  const descendants = current ? collectDialogDescendants(nodes, current.name) : new Set<string>();
  const allowedParents = nodes.filter(node => node !== current && !descendants.has(node.name));
  const move = () => { update({ parentNode: moveParent }); setIsMoveOpen(false); setOpenMenu(null); };

  const treeRows = buildDialogTree(nodes);
  const normalizedSearch = nodeSearch.trim().toLocaleLowerCase();
  const isHiddenByCollapsedParent = (node: StudioDialogNode) => {
    let parentName = node.parentNode || '';
    const visited = new Set<string>();
    while (parentName && !visited.has(parentName)) {
      if (collapsed.has(parentName)) return true;
      visited.add(parentName);
      parentName = nodes.find(parent => parent.name === parentName)?.parentNode || '';
    }
    return false;
  };
  const visibleTreeRows = normalizedSearch
    ? treeRows.filter(({ node }) =>
        `${node.name} ${node.matchIntent} ${node.matchEntityName} ${node.matchEntityValue} ${node.parentNode || ''}`
          .toLocaleLowerCase()
          .includes(normalizedSearch))
    : treeRows.filter(({ node }) => !isHiddenByCollapsedParent(node));

  const nextStep = current?.nextStep || 'WAIT_FOR_REPLY';
  const validation = React.useMemo(
    () => analyzeDialogNodes(nodes, intents.map(intent => intent.name), entities.map(entity => entity.name), entities),
    [nodes, intents, entities],
  );

  return (
    <div className="mx-auto max-w-[1700px] space-y-4">
      <p className="text-xs leading-5 text-slate-500">
        Mục đích (intent) là việc khách muốn làm, như hỏi giá hoặc đặt hàng. Dữ kiện (entity) là thông tin để trả lời đúng, như sản phẩm, số lượng hoặc chi nhánh. Mỗi bước xác định khi nào chạy, lời đáp và bước tiếp theo.
      </p>
      <DialogValidationNotice {...validation} />
      <div className="flex flex-wrap items-center justify-between gap-3 rounded-2xl border border-slate-200 bg-white px-4 py-3 shadow-sm dark:border-slate-800 dark:bg-[#0B1324]">
        <div>
          <h1 className="text-lg font-black text-slate-900 dark:text-white">Luồng hội thoại</h1>
          <p className="mt-0.5 text-xs text-slate-500">Thiết lập nhánh bán hàng, dữ kiện cần hỏi và bước trả lời tiếp theo.</p>
        </div>
        <div className="flex flex-wrap gap-2">
          <button type="button" onClick={() => add('ROUTE')} className="inline-flex items-center gap-1.5 rounded-xl bg-cobalt-600 px-3 py-2 text-xs font-bold text-white hover:bg-cobalt-700"><Plus className="h-4 w-4" />Thêm bước</button>
          <button type="button" disabled={!current || current.type === 'FALLBACK'} onClick={() => current && add('ROUTE', current.name)} className="inline-flex items-center gap-1.5 rounded-xl border border-slate-200 px-3 py-2 text-xs font-bold text-slate-700 hover:border-cobalt-300 disabled:opacity-40 dark:border-slate-700 dark:text-slate-200"><GitBranch className="h-4 w-4" />Bước con</button>
          <button type="button" onClick={() => add('FOLDER')} className="inline-flex items-center gap-1.5 rounded-xl border border-slate-200 px-3 py-2 text-xs font-bold text-slate-700 hover:border-cobalt-300 dark:border-slate-700 dark:text-slate-200"><FolderPlus className="h-4 w-4" />Nhóm bước</button>
          <button type="button" onClick={() => setIsRouteComposerOpen(true)} className="inline-flex items-center gap-1.5 rounded-xl border border-slate-200 px-3 py-2 text-xs font-bold text-slate-700 hover:border-cobalt-300 dark:border-slate-700 dark:text-slate-200"><MoveRight className="h-4 w-4" />Nhánh + bước đích</button>
          <button type="button" onClick={onPreview} className="inline-flex items-center gap-1.5 rounded-xl border border-cyan-200 bg-cyan-50 px-3 py-2 text-xs font-bold text-cyan-800 hover:bg-cyan-100 dark:border-cyan-800 dark:bg-cyan-950 dark:text-cyan-200"><FlaskConical className="h-4 w-4" />Thử hội thoại</button>
        </div>
      </div>
      <div className="grid items-start gap-4 xl:grid-cols-[minmax(390px,0.9fr)_minmax(460px,1.1fr)]">
        <aside className="overflow-hidden rounded-2xl border border-slate-200 bg-slate-50 shadow-sm dark:border-slate-800 dark:bg-[#0B1324]">
          <div className="border-b border-slate-200 bg-white p-4 dark:border-slate-800 dark:bg-[#0B1324]">
            <div className="flex items-center justify-between">
              <h2 className="text-sm font-black">Cây hội thoại</h2>
              <span className="rounded-full bg-slate-100 px-2 py-0.5 text-xs font-bold text-slate-500 dark:bg-slate-800">{nodes.length} bước</span>
            </div>
            <label className="relative mt-3 block">
              <Search className="pointer-events-none absolute left-3 top-2.5 h-4 w-4 text-slate-400" />
              <input value={nodeSearch} onChange={event => setNodeSearch(event.target.value)} className={`${inputClass} pl-9`} placeholder="Tìm bước, mục đích, dữ kiện" aria-label="Tìm bước hội thoại" />
            </label>
            <p className="mt-1.5 text-[11px] text-slate-500" aria-live="polite">{visibleTreeRows.length} / {treeRows.length} bước{normalizedSearch ? ' · Đang xem kết quả tìm kiếm' : ''}</p>
          </div>
          <div className="max-h-[75vh] min-h-80 overflow-y-auto p-3 sm:p-4">
            {visibleTreeRows.length === 0 && <p className="px-3 py-8 text-center text-xs text-slate-400">Không tìm thấy bước phù hợp.</p>}
            {visibleTreeRows.map(row => {
              const childrenCount = nodes.filter(node => node.parentNode === row.node.name).length;
              const responseCount = row.node.nextStep === 'SKIP_USER_INPUT'
                ? nodes.filter(node => node.parentNode === row.node.name && node.matchIntent === row.node.matchIntent && node.matchEntityName && node.matchEntityValue).length
                : 0;
              return (
                <div key={`${row.node.name}-${row.index}`} style={{ marginLeft: `${(normalizedSearch ? 0 : row.depth) * 20}px` }} className="relative mb-3 border-l-2 border-slate-200 pl-4 dark:border-slate-700">
                  <span className="absolute left-0 top-6 w-4 border-t-2 border-slate-200 dark:border-slate-700" />
                  <div className={`relative rounded-xl border bg-white shadow-sm transition ${selected === row.index ? 'border-cobalt-500 ring-2 ring-cobalt-100 dark:ring-cobalt-950' : 'border-slate-200 hover:border-cobalt-300 dark:border-slate-700'} dark:bg-slate-900`}>
                    <button
                      type="button"
                      onClick={() => { setSelected(row.index); setOpenMenu(null); setIsBranchFormOpen(false); }}
                      aria-current={selected === row.index ? 'true' : undefined}
                      className="block w-full px-4 py-3 pr-20 text-left"
                    >
                      <span className="flex items-center gap-2">
                        <span className={`flex h-7 w-7 shrink-0 items-center justify-center rounded-lg ${row.node.type === 'FOLDER' ? 'bg-amber-100 text-amber-700' : row.node.type === 'FALLBACK' ? 'bg-slate-100 text-slate-600' : 'bg-cobalt-50 text-cobalt-700'}`}>
                          {row.node.type === 'FOLDER' ? <FolderPlus className="h-4 w-4" /> : <GitBranch className="h-4 w-4" />}
                        </span>
                        <span className="truncate text-sm font-bold text-slate-900 dark:text-white">{row.node.name}</span>
                      </span>
                      <span className="mt-2 flex flex-wrap gap-1.5 pl-9 text-[11px] text-slate-500">
                        {row.node.matchIntent && <span className="rounded bg-cobalt-50 px-1.5 py-0.5 text-cobalt-700 dark:bg-cobalt-950 dark:text-cobalt-200">#{row.node.matchIntent}</span>}
                        {row.node.matchEntityName && <span className="rounded bg-cyan-50 px-1.5 py-0.5 text-cyan-700 dark:bg-cyan-950 dark:text-cyan-200">@{row.node.matchEntityName}{row.node.matchEntityValue ? `:${row.node.matchEntityValue}` : ''}</span>}
                        {!row.node.matchIntent && !row.node.matchEntityName && <span>{row.node.type === 'WELCOME' ? 'Bắt đầu hội thoại' : row.node.type === 'FALLBACK' ? 'Khi không khớp nhánh nào' : 'Nhóm bước'}</span>}
                      </span>
                      <span className="mt-3 block border-t border-slate-100 pt-2 pl-9 text-[11px] text-slate-500 dark:border-slate-800">
                        {responseCount ? `${responseCount} phản hồi theo dữ kiện` : row.node.responseText ? '1 phản hồi' : '0 phản hồi'} · {childrenCount} bước con · {dialogNodeSubtitle(row.node, nodes)}
                      </span>
                    </button>
                    {childrenCount > 0 && (
                      <button
                        type="button"
                        onClick={() => setCollapsed(previous => {
                          const result = new Set(previous);
                          if (result.has(row.node.name)) result.delete(row.node.name);
                          else result.add(row.node.name);
                          return result;
                        })}
                        className="absolute right-10 top-3 rounded-lg p-1.5 text-slate-400 hover:bg-slate-100 dark:hover:bg-slate-800"
                        aria-label={`${collapsed.has(row.node.name) ? 'Mở' : 'Thu gọn'} bước con của ${row.node.name}`}
                        aria-expanded={!collapsed.has(row.node.name)}
                      >
                        <ChevronDown className={`h-4 w-4 transition-transform ${collapsed.has(row.node.name) ? '-rotate-90' : ''}`} />
                      </button>
                    )}
                    <button
                      type="button"
                      onClick={event => { event.stopPropagation(); setSelected(row.index); setOpenMenu(openMenu === row.index ? null : row.index); }}
                      className="absolute right-2 top-3 rounded-lg p-1.5 text-slate-400 hover:bg-slate-100 dark:hover:bg-slate-800"
                      aria-label={`Mở menu ${row.node.name}`}
                    >
                      <MoreVertical className="h-4 w-4" />
                    </button>
                    {openMenu === row.index && (
                      <div className="grid grid-cols-2 gap-1 border-t border-slate-100 p-1.5 dark:border-slate-700">
                        <DialogMenuButton icon={ChevronRight} label="Thêm bước con" onClick={() => add('ROUTE', row.node.name)} />
                        <DialogMenuButton icon={ArrowUp} label="Thêm bước trước" onClick={() => addRelative(0)} />
                        <DialogMenuButton icon={ArrowDown} label="Thêm bước sau" onClick={() => addRelative(1)} />
                        <DialogMenuButton icon={FolderPlus} label="Thêm nhóm bước" onClick={() => add('FOLDER', row.node.parentNode || '')} />
                        <DialogMenuButton icon={MoveRight} label="Di chuyển" disabled={row.node.type === 'WELCOME' || row.node.type === 'FALLBACK'} onClick={() => { setMoveParent(row.node.parentNode || ''); setIsMoveOpen(true); }} />
                        <DialogMenuButton icon={CopyPlus} label="Nhân bản" disabled={row.node.type === 'WELCOME' || row.node.type === 'FALLBACK'} onClick={duplicate} />
                        <DialogMenuButton icon={GitBranch} label="Chuyển đến" disabled={row.node.type === 'FOLDER' || responseBranches.length > 0} onClick={() => { update({ nextStep: 'JUMP_TO' }); setOpenMenu(null); }} />
                        <DialogMenuButton icon={Trash2} label="Xoá" danger disabled={row.node.type === 'WELCOME' || row.node.type === 'FALLBACK'} onClick={remove} />
                      </div>
                    )}
                  </div>
                </div>
              );
            })}
          </div>
        </aside>
        <main className="min-w-0 rounded-2xl border border-slate-200 bg-white p-5 shadow-sm dark:border-slate-800 dark:bg-[#0B1324] sm:p-6">
          {current ? (
            <div className="space-y-5">
              <DialogPriorityHelp />
              <p className="rounded-xl bg-slate-50 p-3 text-xs leading-5 text-slate-600 dark:bg-slate-900 dark:text-slate-300">{summarizeDialogStep(current, nodes)}</p>
              <div className="flex items-start justify-between gap-3 border-b border-slate-100 pb-4 dark:border-slate-800">
                <div>
                  <p className="text-[10px] font-bold uppercase tracking-[0.18em] text-cobalt-600">Đang chỉnh sửa bước</p>
                  <h2 className="mt-1 text-xl font-black">{current.name}</h2>
                  <p className="mt-1 text-xs text-slate-500">{current.parentNode ? `Bước con của ${current.parentNode}` : 'Bước cấp gốc'} · Ưu tiên {current.priority}</p>
                </div>
                <button
                  type="button"
                  onClick={remove}
                  disabled={current.type === 'WELCOME' || current.type === 'FALLBACK'}
                  className="rounded-xl p-2 text-slate-400 hover:bg-rose-50 hover:text-rose-600 disabled:cursor-not-allowed disabled:opacity-30 dark:hover:bg-rose-950/40"
                  aria-label="Xoá bước hội thoại"
                >
                  <Trash2 className="h-4 w-4" />
                </button>
              </div>
              <div className="grid gap-4 sm:grid-cols-2">
                <DialogNodeNameField key={selected} name={current.name} otherNames={nodes.filter((_, index) => index !== selected).map(node => node.name)} onRename={rename} className={inputClass} />
                <label>
                  <span className={labelClass}>Vai trò của bước</span>
                  <select
                    value={current.type}
                    disabled={current.type === 'WELCOME' || current.type === 'FALLBACK'}
                    onChange={event => update({
                      type: event.target.value as StudioDialogNode['type'],
                      parentNode: ['WELCOME', 'FALLBACK'].includes(event.target.value) ? '' : current.parentNode,
                    })}
                    className={inputClass}
                  >
                    <option value="WELCOME" disabled={nodes.some(node => node !== current && node.type === 'WELCOME')}>Chào mở đầu</option>
                    <option value="ROUTE">Nhánh theo mục đích</option>
                    <option value="FALLBACK" disabled={nodes.some(node => node !== current && node.type === 'FALLBACK')}>Dự phòng khi chưa hiểu</option>
                    <option value="FOLDER">Nhóm bước</option>
                  </select>
                </label>
                <SearchableSelect
                  label="Bước cha"
                  value={current.parentNode || ''}
                  onChange={parentNode => update({ parentNode })}
                  emptyLabel="Cấp gốc"
                  options={allowedParents.map(node => ({ value: node.name, label: node.name }))}
                  disabled={current.type === 'WELCOME' || current.type === 'FALLBACK'}
                />
                <label>
                  <span className={labelClass} title="Trong nhóm nhánh đang xét, số nhỏ được xét trước nếu điều kiện khớp. Mỗi bước cần một số riêng.">Ưu tiên xét (số nhỏ chạy trước)</span>
                  <input type="number" step={1} min={-2147483648} max={2147483647} value={current.priority} onChange={event => update({ priority: Number(event.target.value) })} className={inputClass} />
                </label>
              </div>
              {current.type === 'FOLDER' ? (
                <div className="rounded-2xl border border-amber-200 bg-amber-50 p-5 text-sm leading-6 text-amber-900 dark:border-amber-900 dark:bg-amber-950/30 dark:text-amber-100">
                  <div className="flex items-center gap-2 font-black"><FolderPlus className="h-4 w-4" />Nhóm các nhánh hội thoại</div>
                  <p className="mt-2">Nhóm không gửi lời đáp. Khi luồng đi vào nhóm, BlueAI xét bước con theo điều kiện và ưu tiên. Liên kết nhóm vào luồng để các bước này được chạy.</p>
                </div>
              ) : (
                <>
                  <div role="tablist" aria-label="Cấu hình bước" className="grid grid-cols-3 rounded-xl bg-slate-100 p-1 dark:bg-slate-900">
                    {(['condition', 'response', 'flow'] as const).map(tab => (
                      <button
                        key={tab}
                        type="button"
                        role="tab"
                        aria-selected={inspectorTab === tab}
                        onClick={() => setInspectorTab(tab)}
                        className={`rounded-lg px-2 py-2 text-xs font-bold transition ${
                          inspectorTab === tab
                            ? 'bg-white text-cobalt-700 shadow-sm dark:bg-slate-800 dark:text-cobalt-200'
                            : 'text-slate-500 hover:text-slate-800 dark:hover:text-white'
                        }`}
                      >
                        {tab === 'condition' ? 'Điều kiện' : tab === 'response' ? `Phản hồi${responseBranches.length ? ` (${responseBranches.length})` : ''}` : 'Chuyển bước'}
                      </button>
                    ))}
                  </div>
                  {inspectorTab === 'condition' && (current.type === 'ROUTE' ? (
                    <div className="rounded-2xl border border-cobalt-100 bg-cobalt-50/60 p-4 dark:border-cobalt-900 dark:bg-cobalt-950/30">
                      <p className="mb-1 text-sm font-black text-cobalt-800 dark:text-cobalt-200">Nếu BlueAI nhận diện</p>
                      <p className="mb-3 text-xs text-slate-500">Chọn mục đích của khách, rồi thêm điều kiện dữ kiện nếu cần. Dữ kiện cần thu thập sẽ được hỏi khi còn thiếu.</p>
                      <div className="grid gap-3 md:grid-cols-2">
                        <SearchableSelect label="Mục đích của khách (intent)" value={current.matchIntent || ''} onChange={changeIntent} emptyLabel="Chọn mục đích" options={intents.map(intent => ({ value: intent.name, label: `#${intent.name}` }))} />
                        <SearchableSelect label="Dữ kiện cần hỏi khi thiếu" value={current.requiredEntityName || ''} onChange={requiredEntityName => update({ requiredEntityName })} emptyLabel="Không cần hỏi thêm" options={entities.map(entity => ({ value: entity.name, label: `@${entity.name}` }))} />
                        <SearchableSelect label="Điều kiện dữ kiện (entity)" value={current.matchEntityName || ''} onChange={matchEntityName => update({ matchEntityName, matchEntityValue: '' })} emptyLabel="Không lọc theo dữ kiện" options={entities.map(entity => ({ value: entity.name, label: `@${entity.name}` }))} disabled={responseBranches.length > 0} />
                        <SearchableSelect label="Giá trị chính để khớp" value={current.matchEntityValue || ''} onChange={matchEntityValue => update({ matchEntityValue })} emptyLabel="Mọi giá trị" options={(entities.find(entity => entity.name === current.matchEntityName)?.values || []).map(value => ({ value: value.value, label: value.value }))} disabled={!current.matchEntityName || responseBranches.length > 0} />
                      </div>
                      <p className="mt-3 text-xs leading-5 text-slate-500">Thêm sản phẩm, chi nhánh hoặc giá trị mới ở tab Dữ kiện. Giá trị chính được dùng để khớp; các tên gọi khác giúp nhận diện câu khách nói. Không tự lấy dữ kiện từ câu trước làm sự thật.</p>
                      <DialogContextPolicy value={current.contextReusePolicy} onChange={contextReusePolicy => update({ contextReusePolicy })} className={inputClass} />
                    </div>
                  ) : (
                    <div className="rounded-2xl border border-slate-200 p-4 text-xs text-slate-500 dark:border-slate-700">Bước chào mở đầu hoặc dự phòng không cần điều kiện nhận diện.</div>
                  ))}
                  {inspectorTab === 'response' && (
                    <section className="rounded-2xl border border-slate-200 p-4 dark:border-slate-700">
                      <div className="mb-3 flex flex-wrap items-center justify-between gap-2">
                        <div>
                          <h3 className="text-sm font-black">BlueAI phản hồi</h3>
                          <p className="mt-1 text-xs text-slate-500">Viết lời đáp chung hoặc lời đáp riêng cho từng sản phẩm / chi nhánh.</p>
                        </div>
                        {current.type === 'ROUTE' && (
                          <button
                            type="button"
                            disabled={entities.length === 0}
                            onClick={() => {
                              const entityName = current.matchEntityName || entities[0]?.name || '';
                              setBranchEntity(entityName);
                              setBranchValue(entities.find(entity => entity.name === entityName)?.values[0]?.value || '');
                              setBranchResponse('');
                              setBranchError('');
                              setIsBranchFormOpen(true);
                            }}
                            className="inline-flex items-center gap-1.5 rounded-lg border border-cobalt-200 px-2.5 py-2 text-xs font-bold text-cobalt-700 hover:bg-cobalt-50 disabled:opacity-40 dark:border-cobalt-800 dark:text-cobalt-200"
                          >
                            <Plus className="h-3.5 w-3.5" />Phản hồi theo dữ kiện
                          </button>
                        )}
                      </div>
                      <label className="block">
                        <span className={labelClass}>{responseBranches.length ? 'Lời đáp trước khi xét các nhánh (tuỳ chọn)' : 'Nội dung BlueAI trả lời'}</span>
                        <textarea value={current.responseText} onChange={event => update({ responseText: event.target.value })} maxLength={4000} rows={responseBranches.length ? 2 : 4} className={`${inputClass} resize-y leading-6`} placeholder="Bạn có thể dùng {{location}} để chèn giá trị entity." />
                      </label>
                      {responseBranches.length > 0 && (
                        <div className="mt-4 space-y-3">
                          <p className={labelClass}>{responseBranches.length} phản hồi theo dữ kiện · xét theo thứ tự</p>
                          {responseBranches.length > 8 && (
                            <label className="relative block">
                              <Search className="pointer-events-none absolute left-3 top-2.5 h-4 w-4 text-slate-400" />
                              <input value={branchSearch} onChange={event => { setBranchSearch(event.target.value); setBranchPage(0); }} className={`${inputClass} pl-9`} placeholder="Tìm giá trị entity hoặc nội dung phản hồi" aria-label="Tìm phản hồi theo entity" />
                            </label>
                          )}
                          {visibleResponseBranches.length === 0 && <p className="rounded-xl bg-slate-50 px-3 py-5 text-center text-xs text-slate-500 dark:bg-slate-900">Không tìm thấy phản hồi phù hợp.</p>}
                          {visibleResponseBranches.map(({ node, index }) => (
                            <div key={`${node.name}-${index}`} className="rounded-xl border border-slate-200 bg-slate-50 p-3 dark:border-slate-700 dark:bg-slate-950">
                              <div className="mb-2 flex items-center justify-between gap-2">
                                <span className="text-xs font-bold text-cobalt-700 dark:text-cobalt-200">@{node.matchEntityName}:{node.matchEntityValue}</span>
                                <div className="flex gap-1">
                                  <button type="button" onClick={() => { setSelected(index); setIsBranchFormOpen(false); }} className="rounded-lg px-2 py-1 text-[11px] font-bold text-slate-500 hover:bg-white hover:text-cobalt-700 dark:hover:bg-slate-800">Mở node</button>
                                  <button type="button" onClick={() => removeResponseBranch(index)} className="rounded-lg p-1 text-slate-400 hover:bg-rose-50 hover:text-rose-600" aria-label={`Xoá phản hồi @${node.matchEntityName}:${node.matchEntityValue}`}><Trash2 className="h-3.5 w-3.5" /></button>
                                </div>
                              </div>
                              <textarea maxLength={4000} value={node.responseText} onChange={event => updateAt(index, { responseText: event.target.value })} rows={2} className={`${inputClass} resize-y`} aria-label={`Nội dung phản hồi @${node.matchEntityName}:${node.matchEntityValue}`} />
                            </div>
                          ))}
                          {filteredResponseBranches.length > 8 && (
                            <div className="flex items-center justify-between text-xs text-slate-500">
                              <span>{filteredResponseBranches.length} kết quả · Trang {currentBranchPage + 1}/{branchPageCount}</span>
                              <div className="flex gap-2">
                                <button type="button" disabled={branchPage <= 0} onClick={() => setBranchPage(page => Math.max(0, page - 1))} className="rounded-lg border border-slate-200 px-2.5 py-1.5 font-bold disabled:opacity-40 dark:border-slate-700">Trước</button>
                                <button type="button" disabled={branchPage >= branchPageCount - 1} onClick={() => setBranchPage(page => Math.min(branchPageCount - 1, page + 1))} className="rounded-lg border border-slate-200 px-2.5 py-1.5 font-bold disabled:opacity-40 dark:border-slate-700">Sau</button>
                              </div>
                            </div>
                          )}
                        </div>
                      )}
                      {isBranchFormOpen && current.type === 'ROUTE' && (
                        <div className="mt-4 space-y-3 rounded-xl border border-cobalt-200 bg-cobalt-50/60 p-3 dark:border-cobalt-800 dark:bg-cobalt-950/30">
                          <p className="text-xs font-black text-cobalt-800 dark:text-cobalt-200">Thêm phản hồi có điều kiện</p>
                          <div className="grid gap-3 sm:grid-cols-2">
                            <SearchableSelect
                              label="Loại dữ kiện"
                              value={branchEntity}
                              onChange={value => { setBranchEntity(value); setBranchValue(entities.find(entity => entity.name === value)?.values[0]?.value || ''); }}
                              emptyLabel="Chọn dữ kiện"
                              options={entities.map(entity => ({ value: entity.name, label: `@${entity.name}` }))}
                              disabled={Boolean(current.matchEntityName)}
                            />
                            <SearchableSelect
                              label="Giá trị"
                              value={branchValue}
                              onChange={setBranchValue}
                              emptyLabel="Chọn giá trị"
                              options={(entities.find(entity => entity.name === branchEntity)?.values || []).map(value => ({ value: value.value, label: value.value }))}
                            />
                          </div>
                          <label className="block">
                            <span className={labelClass}>Lời đáp</span>
                            <textarea maxLength={4000} value={branchResponse} onChange={event => setBranchResponse(event.target.value)} rows={2} className={`${inputClass} resize-y`} placeholder="Ví dụ: Chi nhánh {{location}} mở cửa lúc 8 giờ." />
                          </label>
                          {branchError && <p className="text-xs font-bold text-rose-600" role="alert">{branchError}</p>}
                          <div className="flex justify-end gap-2">
                            <button type="button" onClick={() => setIsBranchFormOpen(false)} className="rounded-lg px-3 py-2 text-xs font-bold text-slate-600">Huỷ</button>
                            <button type="button" onClick={addResponseBranch} className="rounded-lg bg-cobalt-600 px-3 py-2 text-xs font-bold text-white">Thêm phản hồi</button>
                          </div>
                        </div>
                      )}
                      <DialogTranslationsEditor node={current} onChange={update} inputClass={inputClass} labelClass={labelClass} />
                      {current.type === 'ROUTE' && current.requiredEntityName && (
                        <label className="mt-4 block">
                          <span className={labelClass}>Câu hỏi khi thiếu dữ kiện</span>
                          <textarea maxLength={1000} value={current.missingEntityPrompt || ''} onChange={event => update({ missingEntityPrompt: event.target.value })} rows={2} className={`${inputClass} resize-y`} placeholder={`Bạn muốn hỏi cho ${current.requiredEntityName} nào?`} />
                        </label>
                      )}
                    </section>
                  )}
                  {inspectorTab === 'flow' && (
                    <div className="space-y-4 rounded-2xl border border-slate-200 bg-slate-50 p-4 dark:border-slate-700 dark:bg-slate-950">
                      <div className="flex items-center gap-2"><CircleDot className="h-4 w-4 text-emerald-500" /><p className="text-xs font-black text-slate-800 dark:text-slate-100">Sau đó BlueAI sẽ</p></div>
                      <div className="grid gap-3 md:grid-cols-2">
                        <label>
                          <span className={labelClass}>Hành động tiếp theo</span>
                          <select value={nextStep} onChange={event => update({ nextStep: event.target.value as StudioDialogNode['nextStep'], jumpToNode: event.target.value === 'JUMP_TO' ? current.jumpToNode || '' : '' })} className={inputClass}>
                            <option value="WAIT_FOR_REPLY" disabled={responseBranches.length > 0}>Chờ người dùng trả lời</option>
                            <option value="SKIP_USER_INPUT">Tự động tiếp tục</option>
                            <option value="JUMP_TO" disabled={responseBranches.length > 0}>Chuyển ngay đến bước đích</option>
                          </select>
                        </label>
                        {nextStep === 'JUMP_TO' && (
                          <SearchableSelect label="Bước đích" value={current.jumpToNode || ''} onChange={jumpToNode => update({ jumpToNode })} emptyLabel="Chọn bước đích" options={nodes.filter(node => node !== current).map(node => ({ value: node.name, label: node.name }))} />
                        )}
                      </div>
                      <p className="text-xs leading-5 text-slate-500">
                        {responseBranches.length > 0
                          ? 'Tự động tiếp tục để chọn phản hồi đúng theo giá trị entity. Xoá các phản hồi có điều kiện nếu muốn đổi hành động.'
                          : nextStep === 'WAIT_FOR_REPLY'
                            ? 'Dừng tại bước này và chờ người dùng gửi câu tiếp theo.'
                            : nextStep === 'SKIP_USER_INPUT'
                              ? 'Không chờ người dùng; xét bước con trước, rồi nhánh cùng cấp có số ưu tiên lớn hơn.'
                              : 'Không chờ người dùng; chuyển thẳng đến bước đích, không xét lại điều kiện của đích.'}
                      </p>
                      {nextStep === 'WAIT_FOR_REPLY' && (
                        <label className="block">
                          <span className={labelClass}>Lời đáp khi câu tiếp theo chưa rõ</span>
                          <textarea maxLength={1000} value={current.irrelevantResponseText || ''} onChange={event => update({ irrelevantResponseText: event.target.value })} rows={3} className={`${inputClass} resize-y`} placeholder="Mình chưa hiểu câu trả lời này. Bạn vui lòng thử lại nhé." />
                          <span className="mt-1.5 block text-[11px] leading-5 text-slate-500">Khi đang chờ ở bước này nhưng chưa hiểu mục đích hoặc dữ kiện của câu mới. Để trống sẽ dùng bước dự phòng.</span>
                        </label>
                      )}
                    </div>
                  )}
                </>
              )}
            </div>
          ) : (
            <EmptySelection label="dialog node" />
          )}
        </main>
      </div>
      {isRouteComposerOpen && (
        <RouteComposer
          nodes={nodes}
          intents={intents}
          defaultParent={current?.type === 'FOLDER' ? current.name : current?.parentNode || ''}
          onClose={() => setIsRouteComposerOpen(false)}
          onCreate={createRouteFlow}
        />
      )}
      {isMoveOpen && current && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-slate-950/50 p-4 backdrop-blur-sm">
          <div className="w-full max-w-md rounded-2xl border border-slate-200 bg-white p-6 shadow-2xl dark:border-slate-700 dark:bg-slate-900">
            <h2 className="text-lg font-black">Di chuyển “{current.name}”</h2>
            <p className="mt-1 text-sm text-slate-500">Chọn bước cha mới; các bước con vẫn đi cùng bước này.</p>
            <div className="mt-5">
              <SearchableSelect label="Bước cha mới" value={moveParent} onChange={setMoveParent} emptyLabel="Cấp gốc" options={allowedParents.map(node => ({ value: node.name, label: node.name }))} />
            </div>
            <div className="mt-6 flex justify-end gap-2">
              <button type="button" onClick={() => setIsMoveOpen(false)} className="rounded-xl border border-slate-200 px-4 py-2 text-sm font-bold dark:border-slate-700">Huỷ</button>
              <button type="button" onClick={move} className="rounded-xl bg-cobalt-600 px-4 py-2 text-sm font-bold text-white">Di chuyển bước</button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
