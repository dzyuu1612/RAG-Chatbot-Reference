import React from 'react';
import {
  Bot, Braces, BrainCircuit, CheckCircle2, Code2, FlaskConical,
  GitBranch, LoaderCircle, MessageSquareText, Plus, Rocket, Save, X,
} from 'lucide-react';
import { blueAiApi, BlueAiApiError, type StudioBotConfiguration } from '../../models/api/blueAiApi';
import { useAppStore } from '../../models/store/useAppStore';
import { TryItOutPanel } from './TryItOutPanel';
import { beginStudioOperation, confirmStudioExit, installStudioExitProtection } from '../../controllers/studio/studioDraftProtection';
import { StudioDiscardDialog, useStudioConfirmation } from './StudioDiscardDialog';
import { StudioTemplateSelector, type StudioCreationTemplate } from './StudioTemplateSelector';
import { ApiKeyPanel } from './ApiKeyPanel';
import { validApiRateLimit } from '../../models/studio/apiKeySettings';
import { compactDraftEntries, validateDialogNodes } from '../../models/studio/studioDrafts';
import { BlueAiCorePanel } from './BlueAiCorePanel';
import { IntentsEditor } from './IntentsEditor';
import { EntitiesEditor } from './EntitiesEditor';
import { DialogEditor } from './DialogEditor';
import { IntegrationPanel } from './IntegrationPanel';
import { errorMessage, inputClass, labelClass } from './StudioPrimitives';

type StudioTab = 'blueai' | 'intents' | 'entities' | 'dialog' | 'integrate';

function copyConfiguration(configuration: StudioBotConfiguration): StudioBotConfiguration {
  return JSON.parse(JSON.stringify(configuration)) as StudioBotConfiguration;
}

/** Top-level orchestrator for the BlueAI Custom studio workspace. */
export const ChatbotStudio: React.FC = () => {
  const { showToast } = useAppStore();
  const [bots, setBots] = React.useState<StudioBotConfiguration['bot'][]>([]);
  const [configuration, setConfiguration] = React.useState<StudioBotConfiguration>();
  const [activeTab, setActiveTab] = React.useState<StudioTab>('blueai');
  const [isLoading, setIsLoading] = React.useState(true);
  const [isSaving, setIsSaving] = React.useState(false);
  const [isPublishing, setIsPublishing] = React.useState(false);
  const [isActivating, setIsActivating] = React.useState(false);
  const [isDirty, setIsDirty] = React.useState(false);
  const [isPreviewOpen, setIsPreviewOpen] = React.useState(false);
  const [isCreateOpen, setIsCreateOpen] = React.useState(false);
  const [newBotName, setNewBotName] = React.useState('Trợ lý BlueAI');
  const [newBotTemplate, setNewBotTemplate] = React.useState<StudioCreationTemplate>('STARTER');
  const [error, setError] = React.useState('');
  const [apiRateDrafts, setApiRateDrafts] = React.useState<Record<string, number>>({});
  const [apiSettingsVersion, setApiSettingsVersion] = React.useState(0);
  const [documentsVersion, setDocumentsVersion] = React.useState(0);
  const studioRef = React.useRef<HTMLElement>(null);
  const draftGuard = React.useRef({ dirty: false, busy: false });
  const discard = useStudioConfirmation();
  const studioLifecycle = React.useRef({ active: true, generation: 0 });
  React.useEffect(() => {
    studioLifecycle.current.active = true;
    return () => { studioLifecycle.current.active = false; studioLifecycle.current.generation += 1; };
  }, []);
  const isBusy = isLoading || isSaving || isPublishing || isActivating;
  const notifyBusy = () => showToast('Đang xử lý cấu hình. Vui lòng chờ hoàn tất trước khi rời hoặc đổi cấu hình.', 'warning');
  React.useEffect(() => installStudioExitProtection(() => studioRef.current, draftGuard.current, notifyBusy, discard.confirm), [showToast, discard.confirm]);

  const loadBot = React.useCallback(async (botId: string) => {
    if (!beginStudioOperation(draftGuard.current)) return;
    const requestGeneration = ++studioLifecycle.current.generation;
    const isCurrentRequest = () => studioLifecycle.current.active && studioLifecycle.current.generation === requestGeneration;
    setIsLoading(true);
    setError('');
    try {
      const result = await blueAiApi.getStudioBot(botId);
      if (!isCurrentRequest()) return;
      setConfiguration(copyConfiguration(result));
      setApiRateDrafts(current => { const copy = { ...current }; delete copy[botId]; return copy; });
      setApiSettingsVersion(current => current + 1);
      setIsPreviewOpen(false);
      draftGuard.current.dirty = false;
      setIsDirty(false);
    } catch (requestError) {
      if (isCurrentRequest()) setError(errorMessage(requestError));
    } finally {
      if (isCurrentRequest()) {
        draftGuard.current.busy = false;
        setIsLoading(false);
      }
    }
  }, []);

  React.useEffect(() => {
    let active = true;
    void blueAiApi.listStudioBots()
      .then(result => {
        if (!active) return;
        setBots(result);
        if (result[0]) return loadBot(result[0].id);
        setIsLoading(false);
      })
      .catch(requestError => {
        if (!active) return;
        setError(errorMessage(requestError));
        setIsLoading(false);
      });
    return () => { active = false; };
  }, [loadBot]);

  const updateConfiguration = (updater: (current: StudioBotConfiguration) => StudioBotConfiguration) => {
    if (draftGuard.current.busy) return;
    setConfiguration(current => current ? updater(copyConfiguration(current)) : current);
    draftGuard.current.dirty = true;
    setIsDirty(true);
  };

  const switchBot = async (botId: string) => {
    if (botId === configuration?.bot.id) return;
    if (await confirmStudioExit(draftGuard.current, discard.confirm, notifyBusy)) void loadBot(botId);
  };

  const createBot = async (event: React.FormEvent) => {
    event.preventDefault();
    if (!newBotName.trim()) return;
    if (!await confirmStudioExit(draftGuard.current, discard.confirm, notifyBusy) || !beginStudioOperation(draftGuard.current)) return;
    setIsLoading(true);
    setError('');
    try {
      const result = await blueAiApi.createStudioBot({
        name: newBotName.trim(),
        description: newBotTemplate !== 'STARTER'
          ? 'DEMO: 6 kịch bản sales, dữ liệu minh họa; không phải báo giá hay đơn hàng thật.'
          : 'Trải nghiệm BlueAI tùy chỉnh cho nghiệp vụ của doanh nghiệp.',
        locale: 'vi-VN',
        timezone: 'Asia/Ho_Chi_Minh',
        includeStarterTemplate: true,
        template: newBotTemplate,
      });
      setBots(current => [result.bot, ...current]);
      setConfiguration(copyConfiguration(result));
      setIsPreviewOpen(false);
      setIsCreateOpen(false);
      if (newBotTemplate === 'SALES_DEMO') setActiveTab('dialog');
      draftGuard.current.dirty = false;
      setIsDirty(false);
      showToast(newBotTemplate === 'RAG_DIALOG_DEMO'
        ? 'Đã tạo demo RAG + Dialog. Chọn tài liệu công khai trước khi phát hành và nhúng.'
        : newBotTemplate === 'SALES_DEMO'
          ? 'Đã tạo bản nháp demo 6 kịch bản. Core/LLM đã tắt; bot đang dùng không thay đổi.'
          : 'Đã tạo cấu hình BlueAI với bộ intent và luồng mẫu.', 'success');
    } catch (requestError) {
      setError(errorMessage(requestError));
    } finally {
      draftGuard.current.busy = false;
      setIsLoading(false);
    }
  };

  const save = async (announce = true): Promise<StudioBotConfiguration | undefined> => {
    if (!configuration || draftGuard.current.busy) return undefined;
    const apiRate = apiRateDrafts[configuration.bot.id];
    if (apiRate !== undefined && !validApiRateLimit(apiRate)) {
      setError('Giới hạn API phải là số nguyên từ 1 đến 1.000 request/phút.');
      return undefined;
    }
    const widgetRpm = configuration.bot.widgetRpm;
    if (widgetRpm !== undefined && widgetRpm !== null && (!Number.isInteger(widgetRpm) || widgetRpm < 1 || widgetRpm > 10_000)) {
      setActiveTab('integrate');
      setError('Trần tin nhắn Widget theo phút (RPM) phải là số nguyên từ 1 đến 10.000.');
      return undefined;
    }
    const widgetRpd = configuration.bot.widgetRpd;
    if (widgetRpd !== undefined && widgetRpd !== null && (!Number.isInteger(widgetRpd) || widgetRpd < 1 || widgetRpd > 1_000_000)) {
      setActiveTab('integrate');
      setError('Trần tin nhắn Widget theo ngày (RPD) phải là số nguyên từ 1 đến 1.000.000.');
      return undefined;
    }
    const intents = configuration.intents.map(intent => ({ ...intent, examples: compactDraftEntries(intent.examples) }));
    const entities = configuration.entities.map(entity => ({
      ...entity,
      values: entity.values.map(value => ({ ...value, synonyms: compactDraftEntries(value.synonyms) })),
    }));
    const invalidIntent = intents.find(intent => !intent.name.trim() || intent.examples.length < 2);
    if (invalidIntent) {
      setActiveTab('intents');
      setError(`Intent #${invalidIntent.name || '(chưa đặt tên)'} cần có tên và ít nhất 2 câu người dùng mẫu.`);
      return undefined;
    }
    const invalidEntity = entities.find(entity => (
      !entity.name.trim()
      || entity.values.length === 0
      || entity.values.some(value => !value.value.trim())
    ));
    if (invalidEntity) {
      setActiveTab('entities');
      setError(`Entity @${invalidEntity.name || '(chưa đặt tên)'} cần có tên và ít nhất một giá trị không để trống.`);
      return undefined;
    }
    const dialogErrors = validateDialogNodes(
      configuration.dialogNodes,
      intents.map(intent => intent.name),
      entities.map(entity => entity.name),
      entities,
    );
    if (dialogErrors.length > 0) {
      setActiveTab('dialog');
      setError(`Kiểm tra luồng hội thoại trước khi lưu (${dialogErrors.length} lỗi): ${dialogErrors.join('\n')}`);
      return undefined;
    }
    if (!beginStudioOperation(draftGuard.current)) return undefined;
    setIsSaving(true);
    setError('');
    try {
      const saved = await blueAiApi.saveStudioBotConfiguration(configuration.bot.id, {
        expectedRevision: configuration.bot.draftRevision,
        name: configuration.bot.name,
        description: configuration.bot.description,
        locale: configuration.bot.locale,
        timezone: configuration.bot.timezone,
        blueAiCoreEnabled: configuration.bot.blueAiCoreEnabled !== false,
        dialogEnabled: configuration.bot.dialogEnabled !== false,
        widgetDocumentIds: configuration.bot.widgetDocumentIds || [],
        customInstructions: configuration.bot.customInstructions || '',
        customization: configuration.customization || configuration.bot.customization || {},
        allowedOrigins: configuration.bot.allowedOrigins ?? '',
        widgetRpm: configuration.bot.widgetRpm ?? null,
        widgetRpd: configuration.bot.widgetRpd ?? null,
        intents,
        entities,
        dialogNodes: configuration.dialogNodes,
      });
      if (apiRate !== undefined) {
        try {
          await blueAiApi.saveStudioApiKeySettings(saved.bot.id, apiRate);
        } catch (apiKeyError) {
          // Configuration revision already advanced on the server; keep local draftRevision aligned.
          setConfiguration(copyConfiguration(saved));
          setBots(current => current.map(bot => bot.id === saved.bot.id ? saved.bot : bot));
          throw apiKeyError;
        }
      }
      setConfiguration(copyConfiguration(saved));
      setApiRateDrafts(current => { const copy = { ...current }; delete copy[saved.bot.id]; return copy; });
      setApiSettingsVersion(current => current + 1);
      setBots(current => current.map(bot => bot.id === saved.bot.id ? saved.bot : bot));
      draftGuard.current.dirty = false;
      setIsDirty(false);
      if (announce) showToast(`Đã lưu bản nháp r${saved.bot.draftRevision}.`, 'success');
      return saved;
    } catch (requestError) {
      if (requestError instanceof BlueAiApiError && requestError.code === 'WIDGET_DOCUMENT_UNAVAILABLE') {
        setActiveTab('blueai');
        setDocumentsVersion(current => current + 1);
      }
      setError(errorMessage(requestError));
      return undefined;
    } finally {
      draftGuard.current.busy = false;
      setIsSaving(false);
    }
  };

  const openPreview = async () => {
    if (draftGuard.current.busy) return;
    const saved = isDirty ? await save(false) : configuration;
    if (saved) setIsPreviewOpen(true);
  };

  const publish = async () => {
    if (draftGuard.current.busy) return;
    const saved = isDirty ? await save(false) : configuration;
    if (!saved || !beginStudioOperation(draftGuard.current)) return;
    setIsPublishing(true);
    setError('');
    try {
      const release = await blueAiApi.publishStudioBot(saved.bot.id);
      const refreshed = await blueAiApi.getStudioBot(saved.bot.id);
      setConfiguration(copyConfiguration(refreshed));
      setBots(current => current.map(bot => bot.id === refreshed.bot.id ? refreshed.bot : bot));
      setActiveTab('integrate');
      showToast(`Đã phát hành release r${release.revision}.`, 'success');
    } catch (requestError) {
      if (requestError instanceof BlueAiApiError && requestError.code === 'WIDGET_DOCUMENT_UNAVAILABLE') {
        setActiveTab('blueai');
        setDocumentsVersion(current => current + 1);
      }
      setError(errorMessage(requestError));
    } finally {
      draftGuard.current.busy = false;
      setIsPublishing(false);
    }
  };

  const activate = async () => {
    if (!configuration || configuration.bot.status !== 'PUBLISHED' || draftGuard.current.busy) return;
    if (isDirty) {
      setError('Bản nháp đang có thay đổi chưa phát hành. Hãy bấm "Phát hành" trước khi áp dụng cho Hỏi BlueAI.');
      return;
    }
    if (!beginStudioOperation(draftGuard.current)) return;
    setIsActivating(true);
    setError('');
    try {
      const activated = await blueAiApi.activateStudioBot(configuration.bot.id);
      setConfiguration(copyConfiguration(activated));
      setBots(current => current.map(bot => ({ ...bot, active: bot.id === activated.bot.id })));
      showToast('Đã áp dụng cấu hình cho màn Hỏi BlueAI.', 'success');
    } catch (requestError) {
      setError(errorMessage(requestError));
    } finally {
      draftGuard.current.busy = false;
      setIsActivating(false);
    }
  };

  if (isLoading && !configuration) {
    return <div className="flex flex-1 items-center justify-center"><LoaderCircle className="h-7 w-7 animate-spin text-cobalt-600" aria-label="Đang tải BlueAI Custom" /></div>;
  }

  if (!configuration) {
    return (
      <div className="flex flex-1 items-center justify-center overflow-y-auto bg-ambient-grid p-6">
        <div className="w-full max-w-lg rounded-3xl border border-slate-200 bg-white p-8 text-center shadow-xl dark:border-slate-800 dark:bg-slate-950">
          <div className="mx-auto flex h-14 w-14 items-center justify-center rounded-2xl bg-cobalt-50 text-cobalt-600 dark:bg-cobalt-950 dark:text-cobalt-300"><Bot className="h-7 w-7" /></div>
          <h1 className="mt-5 text-2xl font-black text-slate-900 dark:text-white">Tạo cấu hình BlueAI đầu tiên</h1>
          <p className="mx-auto mt-2 max-w-md text-sm leading-6 text-slate-500">BlueAI sẽ tạo sẵn intent chào hỏi, giờ làm việc, entity chi nhánh và luồng fallback để bạn có thể thử ngay.</p>
          {error && <p className="mt-4 rounded-xl bg-rose-50 px-4 py-3 text-sm text-rose-700 dark:bg-rose-950/40 dark:text-rose-300">{error}</p>}
          <form onSubmit={createBot} className="mt-6 space-y-3">
            <StudioTemplateSelector value={newBotTemplate} onChange={setNewBotTemplate} />
            <div className="flex gap-2">
              <input value={newBotName} onChange={event => setNewBotName(event.target.value)} className={inputClass} aria-label="Tên cấu hình" />
              <button type="submit" className="shrink-0 rounded-xl bg-cobalt-600 px-5 py-2 text-sm font-bold text-white hover:bg-cobalt-700">Tạo cấu hình</button>
            </div>
          </form>
        </div>
      </div>
    );
  }

  const tabs: { id: StudioTab; label: string; icon: React.ComponentType<{ className?: string }>; count?: number }[] = [
    { id: 'blueai', label: 'BlueAI chính', icon: BrainCircuit },
    { id: 'intents', label: 'Mục đích (intent)', icon: MessageSquareText, count: configuration.intents.length },
    { id: 'entities', label: 'Dữ kiện (entity)', icon: Braces, count: configuration.entities.length },
    { id: 'dialog', label: 'Luồng hội thoại', icon: GitBranch, count: configuration.dialogNodes.length },
    { id: 'integrate', label: 'Tích hợp', icon: Code2 },
  ];

  return (
    <section ref={studioRef} aria-busy={isBusy} className="relative flex min-w-0 flex-1 flex-col overflow-hidden bg-slate-50 dark:bg-[#060B14]">
      <header className="border-b border-slate-200 bg-white px-4 py-3 dark:border-slate-800 dark:bg-[#0B1324] sm:px-6">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="flex min-w-0 items-center gap-3">
            <div className="flex h-10 w-10 shrink-0 items-center justify-center rounded-2xl bg-gradient-to-br from-cobalt-600 to-cyan-500 text-white shadow-lg shadow-cobalt-500/20"><Bot className="h-5 w-5" /></div>
            <div className="min-w-0">
              <div className="flex items-center gap-2">
                <select
                  value={configuration.bot.id}
                  onChange={event => void switchBot(event.target.value)}
                  disabled={isBusy}
                  className="max-w-64 truncate bg-transparent text-base font-black text-slate-900 outline-none dark:text-white"
                  aria-label="Chọn cấu hình BlueAI"
                >
                  {bots.map(botItem => <option key={botItem.id} value={botItem.id}>{botItem.name}</option>)}
                </select>
                <span className={`rounded-full px-2 py-0.5 text-[10px] font-black uppercase ${configuration.bot.status === 'PUBLISHED' ? 'bg-emerald-100 text-emerald-700 dark:bg-emerald-950 dark:text-emerald-300' : 'bg-amber-100 text-amber-700 dark:bg-amber-950 dark:text-amber-300'}`}>{configuration.bot.status}</span>
                {configuration.bot.active && <span className="rounded-full bg-cyan-100 px-2 py-0.5 text-[10px] font-black text-cyan-700 dark:bg-cyan-950 dark:text-cyan-300">Đang dùng cho Hỏi BlueAI</span>}
              </div>
              <p className="text-[11px] text-slate-500" role="status">Bản nháp r{configuration.bot.draftRevision}{isBusy ? ' • Đang xử lý, vui lòng chờ' : isDirty ? ' • Có thay đổi chưa lưu' : ' • Đã đồng bộ'}</p>
            </div>
            <button type="button" disabled={isBusy} onClick={() => setIsCreateOpen(true)} className="rounded-xl border border-slate-200 p-2 text-slate-500 hover:border-cobalt-300 hover:text-cobalt-600 disabled:opacity-40 dark:border-slate-700" title="Tạo cấu hình BlueAI khác" aria-label="Tạo cấu hình BlueAI khác"><Plus className="h-4 w-4" /></button>
          </div>
          <fieldset disabled={isBusy} className="flex flex-wrap items-center gap-2">
            <button type="button" onClick={() => void openPreview()} disabled={isSaving} className="inline-flex items-center gap-2 rounded-xl border border-slate-200 bg-white px-3.5 py-2 text-xs font-bold text-slate-700 hover:border-cobalt-300 hover:text-cobalt-700 disabled:opacity-50 dark:border-slate-700 dark:bg-slate-900 dark:text-slate-200"><FlaskConical className="h-4 w-4" />Thử BlueAI</button>
            <button type="button" onClick={() => void save()} disabled={!isDirty || isSaving} className="inline-flex items-center gap-2 rounded-xl border border-cobalt-200 bg-cobalt-50 px-3.5 py-2 text-xs font-bold text-cobalt-700 hover:bg-cobalt-100 disabled:cursor-not-allowed disabled:opacity-45 dark:border-cobalt-800 dark:bg-cobalt-950 dark:text-cobalt-200">{isSaving ? <LoaderCircle className="h-4 w-4 animate-spin" /> : <Save className="h-4 w-4" />}Lưu nháp</button>
            <button type="button" onClick={() => void publish()} disabled={isPublishing || isSaving} className="inline-flex items-center gap-2 rounded-xl bg-cobalt-600 px-3.5 py-2 text-xs font-bold text-white shadow-md shadow-cobalt-500/20 hover:bg-cobalt-700 disabled:opacity-50">{isPublishing ? <LoaderCircle className="h-4 w-4 animate-spin" /> : <Rocket className="h-4 w-4" />}Phát hành</button>
            {configuration.bot.status === 'PUBLISHED' && !configuration.bot.active && <button type="button" onClick={() => void activate()} disabled={isActivating || isSaving} className="inline-flex items-center gap-2 rounded-xl border border-cyan-200 bg-cyan-50 px-3.5 py-2 text-xs font-bold text-cyan-800 hover:bg-cyan-100 disabled:opacity-50 dark:border-cyan-800 dark:bg-cyan-950 dark:text-cyan-200">{isActivating ? <LoaderCircle className="h-4 w-4 animate-spin" /> : <CheckCircle2 className="h-4 w-4" />}Áp dụng cho Hỏi BlueAI</button>}
          </fieldset>
        </div>
      </header>

      <nav className="flex shrink-0 gap-1 overflow-x-auto border-b border-slate-200 bg-white px-4 dark:border-slate-800 dark:bg-[#0B1324] sm:px-6" aria-label="Các khu vực BlueAI Custom">
        {tabs.map(tab => {
          const Icon = tab.icon;
          return <button key={tab.id} type="button" disabled={isBusy} onClick={() => setActiveTab(tab.id)} className={`flex items-center gap-2 border-b-2 px-3 py-3 text-xs font-bold transition-colors ${activeTab === tab.id ? 'border-cobalt-600 text-cobalt-700 dark:text-cobalt-300' : 'border-transparent text-slate-500 hover:text-slate-800 dark:hover:text-slate-200'}`}><Icon className="h-4 w-4" />{tab.label}{tab.count !== undefined && <span className="rounded-full bg-slate-100 px-1.5 py-0.5 text-[10px] dark:bg-slate-800">{tab.count}</span>}</button>;
        })}
      </nav>

      {error && <div className="mx-4 mt-4 flex items-start justify-between gap-3 rounded-xl border border-rose-200 bg-rose-50 px-4 py-3 text-sm text-rose-700 dark:border-rose-900 dark:bg-rose-950/40 dark:text-rose-300 sm:mx-6"><span className="whitespace-pre-line">{error}</span><button type="button" onClick={() => setError('')} aria-label="Đóng lỗi"><X className="h-4 w-4" /></button></div>}

      <div className="flex-1 overflow-y-auto p-4 sm:p-6">
        <fieldset disabled={isBusy} className="min-w-0">
          {(activeTab === 'blueai' || activeTab === 'integrate') && <div className="mx-auto mb-5 max-w-4xl"><ApiKeyPanel key={`${configuration.bot.id}:${configuration.bot.publishedReleaseId || 'draft'}:${apiSettingsVersion}`} botId={configuration.bot.id} releaseId={configuration.bot.publishedReleaseId} limitOverride={apiRateDrafts[configuration.bot.id]} onLimitChange={limit => { setApiRateDrafts(current => ({ ...current, [configuration.bot.id]: limit })); draftGuard.current.dirty = true; setIsDirty(true); }} /></div>}
          {activeTab === 'blueai' && <BlueAiCorePanel key={configuration.bot.id} documentsVersion={documentsVersion} configuration={configuration} onChange={bot => updateConfiguration(current => ({ ...current, bot }))} onCustomizationChange={customization => updateConfiguration(current => ({ ...current, customization }))} />}
          {activeTab === 'intents' && <IntentsEditor key={configuration.bot.id} intents={configuration.intents} onChange={intents => updateConfiguration(current => ({ ...current, intents }))} />}
          {activeTab === 'entities' && <EntitiesEditor key={configuration.bot.id} entities={configuration.entities} onChange={entities => updateConfiguration(current => ({ ...current, entities }))} />}
          {activeTab === 'dialog' && <DialogEditor key={configuration.bot.id} nodes={configuration.dialogNodes} intents={configuration.intents} entities={configuration.entities} onChange={dialogNodes => updateConfiguration(current => ({ ...current, dialogNodes }))} onPreview={() => void openPreview()} />}
          {activeTab === 'integrate' && <IntegrationPanel configuration={configuration} onBotChange={bot => updateConfiguration(current => ({ ...current, bot }))} />}
        </fieldset>
      </div>

      {discard.message && <StudioDiscardDialog message={discard.message} onDecision={discard.decide} />}

      {isPreviewOpen && <TryItOutPanel
        key={configuration.bot.id}
        botId={configuration.bot.id}
        botName={configuration.bot.name}
        welcomeMessage={configuration.bot.dialogEnabled !== false ? configuration.dialogNodes.find(node => node.type === 'WELCOME')?.responseText : undefined}
        blueAiCoreEnabled={configuration.bot.blueAiCoreEnabled !== false}
        dialogEnabled={configuration.bot.dialogEnabled !== false}
        customization={configuration.customization || configuration.bot.customization}
        onClose={() => setIsPreviewOpen(false)}
      />}

      {isCreateOpen && (
        <div className="absolute inset-0 z-50 flex items-center justify-center bg-slate-950/55 p-4 backdrop-blur-sm">
          <form onSubmit={createBot} className="w-full max-w-md rounded-2xl border border-slate-200 bg-white p-6 shadow-2xl dark:border-slate-700 dark:bg-slate-900">
            <fieldset disabled={isBusy}>
              <div className="flex items-center justify-between"><h2 className="text-lg font-black">Tạo cấu hình BlueAI mới</h2><button type="button" onClick={() => setIsCreateOpen(false)} className="rounded-lg p-1.5 text-slate-400 hover:bg-slate-100 dark:hover:bg-slate-800"><X className="h-4 w-4" /></button></div>
              <p className="mt-1 text-sm text-slate-500">Khởi tạo bản cấu hình dùng chung cho BlueAI với dữ liệu mẫu tiếng Việt.</p>
              <label className="mt-5 block"><span className={labelClass}>Tên cấu hình</span><input value={newBotName} onChange={event => setNewBotName(event.target.value)} className={inputClass} autoFocus /></label>
              <StudioTemplateSelector value={newBotTemplate} onChange={setNewBotTemplate} />
              <div className="mt-5 flex justify-end gap-2"><button type="button" onClick={() => setIsCreateOpen(false)} className="rounded-xl px-4 py-2 text-sm font-bold text-slate-600 hover:bg-slate-100 dark:text-slate-300 dark:hover:bg-slate-800">Huỷ</button><button type="submit" className="rounded-xl bg-cobalt-600 px-4 py-2 text-sm font-bold text-white hover:bg-cobalt-700">Tạo với dữ liệu mẫu</button></div>
            </fieldset>
          </form>
        </div>
      )}
    </section>
  );
};
