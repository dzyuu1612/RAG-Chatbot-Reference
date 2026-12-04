import React from 'react';
import { hubCoreApi, type HubCoreApi } from '../../models/hubcore/hubCoreApi';
import {
  DEFAULT_HUBCORE_AUTH_HEADER,
  DEFAULT_HUBCORE_BLOCKED_FIELDS,
  DEFAULT_HUBCORE_ENDPOINT_PATH,
  DEFAULT_HUBCORE_MAX_RECORDS,
  DEFAULT_HUBCORE_SCOPES,
  DEFAULT_HUBCORE_TIMEOUT_MS,
  type HubCoreAuthHeader,
  type HubCoreConfigView,
  type HubCoreScope,
  type HubCoreTestPreviewRequest,
  type HubCoreTestPreviewResponse,
  type UpdateHubCoreConfigRequest,
} from '../../models/hubcore/hubCoreTypes';
import {
  formatFieldList,
  isValidAuthHeader,
  normalizeAllowedScopes,
  normalizeEndpointPath,
  parseFieldList,
  validateHubCoreDraft,
  validateHubCoreUrl,
  type HubCoreUrlValidationOptions,
  type HubCoreValidationErrors,
} from '../../models/hubcore/hubCoreValidation';

export interface HubCoreDraftState {
  enabled: boolean;
  hubCoreUrl: string;
  apiKeyInput: string;
  clearApiKey: boolean;
  authHeaderName: HubCoreAuthHeader;
  endpointPath: string;
  allowedScopes: HubCoreScope[];
  allowedFieldsText: string;
  blockedFieldsText: string;
  maxRecordsInput: string;
  timeoutMsInput: string;
  sampleQuery: string;
}

export interface UseHubCoreControllerOptions {
  api?: HubCoreApi;
  urlValidationOptions?: HubCoreUrlValidationOptions;
  onSaved?: (config: HubCoreConfigView) => void;
}

function createDefaultDraft(sampleQuery = ''): HubCoreDraftState {
  return {
    enabled: false,
    hubCoreUrl: '',
    apiKeyInput: '',
    clearApiKey: false,
    authHeaderName: DEFAULT_HUBCORE_AUTH_HEADER,
    endpointPath: DEFAULT_HUBCORE_ENDPOINT_PATH,
    allowedScopes: [...DEFAULT_HUBCORE_SCOPES],
    allowedFieldsText: '',
    blockedFieldsText: formatFieldList(DEFAULT_HUBCORE_BLOCKED_FIELDS),
    maxRecordsInput: String(DEFAULT_HUBCORE_MAX_RECORDS),
    timeoutMsInput: String(DEFAULT_HUBCORE_TIMEOUT_MS),
    sampleQuery,
  };
}

function configToDraft(config: HubCoreConfigView, sampleQuery = ''): HubCoreDraftState {
  const isUnconfigured = !config.updatedAt && !config.hubCoreUrl && !config.apiKeyConfigured;
  const blockedFields =
    isUnconfigured && (!config.blockedFields || config.blockedFields.length === 0)
      ? DEFAULT_HUBCORE_BLOCKED_FIELDS
      : config.blockedFields ?? [];
  const scopes =
    isUnconfigured && (!config.allowedScopes || config.allowedScopes.length === 0)
      ? DEFAULT_HUBCORE_SCOPES
      : normalizeAllowedScopes(config.allowedScopes ?? []);

  return {
    enabled: Boolean(config.enabled),
    hubCoreUrl: config.hubCoreUrl ?? '',
    // Never populate raw secret from server; only masked hint is shown from savedConfig.
    apiKeyInput: '',
    clearApiKey: false,
    authHeaderName: isValidAuthHeader(config.authHeaderName)
      ? config.authHeaderName
      : DEFAULT_HUBCORE_AUTH_HEADER,
    endpointPath: config.endpointPath?.trim() || DEFAULT_HUBCORE_ENDPOINT_PATH,
    allowedScopes: scopes,
    allowedFieldsText: formatFieldList(config.allowedFields),
    blockedFieldsText: formatFieldList(blockedFields),
    maxRecordsInput: String(
      Number.isFinite(config.maxRecords) && config.maxRecords > 0
        ? config.maxRecords
        : DEFAULT_HUBCORE_MAX_RECORDS,
    ),
    timeoutMsInput: String(
      Number.isFinite(config.timeoutMs) && config.timeoutMs > 0
        ? config.timeoutMs
        : DEFAULT_HUBCORE_TIMEOUT_MS,
    ),
    sampleQuery,
  };
}

function serializeComparableDraft(draft: HubCoreDraftState): string {
  return JSON.stringify({
    enabled: draft.enabled,
    hubCoreUrl: draft.hubCoreUrl.trim(),
    authHeaderName: draft.authHeaderName,
    endpointPath: normalizeEndpointPath(draft.endpointPath),
    allowedScopes: [...normalizeAllowedScopes(draft.allowedScopes)].sort(),
    allowedFields: parseFieldList(draft.allowedFieldsText),
    blockedFields: parseFieldList(draft.blockedFieldsText),
    maxRecordsInput: draft.maxRecordsInput.trim(),
    timeoutMsInput: draft.timeoutMsInput.trim(),
  });
}

function parseNumericInput(raw: string): number {
  const trimmed = raw.trim();
  if (!trimmed) return Number.NaN;
  return Number(trimmed);
}

function toErrorMessage(error: unknown, fallback: string): string {
  return error instanceof Error && error.message ? error.message : fallback;
}

/**
 * MVC Controller hook for Studio HubCore connector configuration, secret rotation,
 * data governance rules, and live filtered data preview.
 */
export function useHubCoreController(
  botId: string,
  options: UseHubCoreControllerOptions = {},
) {
  const api = options.api ?? hubCoreApi;
  const onSavedRef = React.useRef(options.onSaved);
  onSavedRef.current = options.onSaved;
  const urlOptionsRef = React.useRef(options.urlValidationOptions);
  urlOptionsRef.current = options.urlValidationOptions;

  const [savedConfig, setSavedConfig] = React.useState<HubCoreConfigView | null>(null);
  const [baselineDraft, setBaselineDraft] = React.useState<HubCoreDraftState>(() => createDefaultDraft());
  const [draft, setDraft] = React.useState<HubCoreDraftState>(() => createDefaultDraft());
  const [isLoading, setIsLoading] = React.useState(true);
  const [isSaving, setIsSaving] = React.useState(false);
  const [isTesting, setIsTesting] = React.useState(false);
  const [loadError, setLoadError] = React.useState('');
  const [saveError, setSaveError] = React.useState('');
  const [saveSuccessMessage, setSaveSuccessMessage] = React.useState('');
  const [previewError, setPreviewError] = React.useState('');
  const [previewResult, setPreviewResult] = React.useState<HubCoreTestPreviewResponse | null>(null);
  const [validationErrors, setValidationErrors] = React.useState<HubCoreValidationErrors>({});

  const requestGenRef = React.useRef(0);
  const mountedRef = React.useRef(true);

  React.useEffect(() => {
    mountedRef.current = true;
    return () => {
      mountedRef.current = false;
      requestGenRef.current += 1;
    };
  }, []);

  const loadConfig = React.useCallback(async () => {
    if (!botId) {
      setIsLoading(false);
      return;
    }
    const generation = ++requestGenRef.current;
    setIsLoading(true);
    setLoadError('');
    setSaveError('');
    setSaveSuccessMessage('');
    setPreviewError('');
    setPreviewResult(null);
    setValidationErrors({});

    try {
      const config = await api.getHubCoreConfig(botId);
      if (!mountedRef.current || requestGenRef.current !== generation) return;
      const nextDraft = configToDraft(config);
      setSavedConfig(config);
      setBaselineDraft(nextDraft);
      setDraft(nextDraft);
    } catch (error) {
      if (!mountedRef.current || requestGenRef.current !== generation) return;
      const fallback = createDefaultDraft();
      setSavedConfig(null);
      setBaselineDraft(fallback);
      setDraft(fallback);
      setLoadError(toErrorMessage(error, 'Không thể tải cấu hình HubCore của bot.'));
    } finally {
      if (mountedRef.current && requestGenRef.current === generation) {
        setIsLoading(false);
      }
    }
  }, [api, botId]);

  React.useEffect(() => {
    void loadConfig();
  }, [loadConfig]);

  const isDirty = React.useMemo(() => {
    if (draft.apiKeyInput.trim().length > 0 || draft.clearApiKey) return true;
    return serializeComparableDraft(draft) !== serializeComparableDraft(baselineDraft);
  }, [draft, baselineDraft]);

  const clearFeedbackOnEdit = React.useCallback(() => {
    setSaveSuccessMessage('');
    setSaveError('');
  }, []);

  const setEnabled = React.useCallback((enabled: boolean) => {
    clearFeedbackOnEdit();
    setDraft(current => ({ ...current, enabled }));
    setValidationErrors(current => ({ ...current, hubCoreUrl: undefined }));
  }, [clearFeedbackOnEdit]);

  const setHubCoreUrl = React.useCallback((hubCoreUrl: string) => {
    clearFeedbackOnEdit();
    setDraft(current => ({ ...current, hubCoreUrl }));
    setValidationErrors(current => ({ ...current, hubCoreUrl: undefined }));
  }, [clearFeedbackOnEdit]);

  const setApiKeyInput = React.useCallback((apiKeyInput: string) => {
    clearFeedbackOnEdit();
    setDraft(current => ({
      ...current,
      apiKeyInput,
      clearApiKey: apiKeyInput.trim().length > 0 ? false : current.clearApiKey,
    }));
  }, [clearFeedbackOnEdit]);

  const requestClearApiKey = React.useCallback(() => {
    clearFeedbackOnEdit();
    setDraft(current => ({
      ...current,
      apiKeyInput: '',
      clearApiKey: true,
    }));
  }, [clearFeedbackOnEdit]);

  const cancelClearApiKey = React.useCallback(() => {
    clearFeedbackOnEdit();
    setDraft(current => ({ ...current, clearApiKey: false }));
  }, [clearFeedbackOnEdit]);

  const setAuthHeaderName = React.useCallback((authHeaderName: HubCoreAuthHeader) => {
    clearFeedbackOnEdit();
    setDraft(current => ({ ...current, authHeaderName }));
  }, [clearFeedbackOnEdit]);

  const setEndpointPath = React.useCallback((endpointPath: string) => {
    clearFeedbackOnEdit();
    setDraft(current => ({ ...current, endpointPath }));
    setValidationErrors(current => ({ ...current, endpointPath: undefined }));
  }, [clearFeedbackOnEdit]);

  const toggleScope = React.useCallback((scope: HubCoreScope) => {
    clearFeedbackOnEdit();
    setDraft(current => {
      const exists = current.allowedScopes.includes(scope);
      const nextScopes = exists
        ? current.allowedScopes.filter(item => item !== scope)
        : [...current.allowedScopes, scope];
      return { ...current, allowedScopes: nextScopes };
    });
  }, [clearFeedbackOnEdit]);

  const setAllowedFieldsText = React.useCallback((allowedFieldsText: string) => {
    clearFeedbackOnEdit();
    setDraft(current => ({ ...current, allowedFieldsText }));
  }, [clearFeedbackOnEdit]);

  const setBlockedFieldsText = React.useCallback((blockedFieldsText: string) => {
    clearFeedbackOnEdit();
    setDraft(current => ({ ...current, blockedFieldsText }));
  }, [clearFeedbackOnEdit]);

  const applySuggestedBlockedFields = React.useCallback(() => {
    clearFeedbackOnEdit();
    setDraft(current => {
      const merged = parseFieldList(
        `${current.blockedFieldsText}, ${DEFAULT_HUBCORE_BLOCKED_FIELDS.join(', ')}`,
      );
      return { ...current, blockedFieldsText: merged.join(', ') };
    });
  }, [clearFeedbackOnEdit]);

  const setMaxRecordsInput = React.useCallback((maxRecordsInput: string) => {
    clearFeedbackOnEdit();
    setDraft(current => ({ ...current, maxRecordsInput }));
    setValidationErrors(current => ({ ...current, maxRecords: undefined }));
  }, [clearFeedbackOnEdit]);

  const setTimeoutMsInput = React.useCallback((timeoutMsInput: string) => {
    clearFeedbackOnEdit();
    setDraft(current => ({ ...current, timeoutMsInput }));
    setValidationErrors(current => ({ ...current, timeoutMs: undefined }));
  }, [clearFeedbackOnEdit]);

  const setSampleQuery = React.useCallback((sampleQuery: string) => {
    setDraft(current => ({ ...current, sampleQuery }));
  }, []);

  const resetDraft = React.useCallback(() => {
    setValidationErrors({});
    setSaveError('');
    setSaveSuccessMessage('');
    setDraft(current => ({
      ...(savedConfig ? configToDraft(savedConfig, current.sampleQuery) : createDefaultDraft(current.sampleQuery)),
    }));
  }, [savedConfig]);

  const saveConfig = React.useCallback(async (): Promise<HubCoreConfigView | undefined> => {
    if (!botId || isSaving) return undefined;

    const maxRecords = parseNumericInput(draft.maxRecordsInput);
    const timeoutMs = parseNumericInput(draft.timeoutMsInput);
    const errors = validateHubCoreDraft({
      enabled: draft.enabled,
      hubCoreUrl: draft.hubCoreUrl,
      endpointPath: draft.endpointPath,
      maxRecords,
      timeoutMs,
      urlOptions: urlOptionsRef.current,
    });
    setValidationErrors(errors);
    if (Object.keys(errors).length > 0) {
      return undefined;
    }

    const normalizedUrl = draft.hubCoreUrl.trim()
      ? validateHubCoreUrl(draft.hubCoreUrl, urlOptionsRef.current).normalizedUrl
      : '';
    const payload: UpdateHubCoreConfigRequest = {
      enabled: draft.enabled,
      hubCoreUrl: normalizedUrl,
      authHeaderName: draft.authHeaderName,
      endpointPath: normalizeEndpointPath(draft.endpointPath),
      allowedScopes: normalizeAllowedScopes(draft.allowedScopes),
      allowedFields: parseFieldList(draft.allowedFieldsText),
      blockedFields: parseFieldList(draft.blockedFieldsText),
      maxRecords,
      timeoutMs,
    };

    const trimmedApiKey = draft.apiKeyInput.trim();
    if (trimmedApiKey.length > 0) {
      payload.apiKey = trimmedApiKey;
      payload.clearApiKey = false;
    } else if (draft.clearApiKey) {
      payload.clearApiKey = true;
    }

    setIsSaving(true);
    setSaveError('');
    setSaveSuccessMessage('');

    try {
      const updated = await api.saveHubCoreConfig(botId, payload);
      if (!mountedRef.current) return updated;
      const cleanDraft = configToDraft(updated, draft.sampleQuery);
      setSavedConfig(updated);
      setBaselineDraft(cleanDraft);
      // Explicitly wipe raw API key draft after save; only masked hint on savedConfig remains.
      setDraft(cleanDraft);
      setSaveSuccessMessage(
        'Đã lưu cấu hình HubCore thành công. Phát hành lại bot để áp dụng snapshot mới cho AI Agent nhúng.',
      );
      onSavedRef.current?.(updated);
      return updated;
    } catch (error) {
      if (mountedRef.current) {
        setSaveError(toErrorMessage(error, 'Không thể lưu cấu hình HubCore.'));
      }
      return undefined;
    } finally {
      if (mountedRef.current) {
        setIsSaving(false);
      }
    }
  }, [api, botId, draft, isSaving]);

  const testPreview = React.useCallback(async (): Promise<HubCoreTestPreviewResponse | undefined> => {
    if (!botId || isTesting) return undefined;

    const maxRecords = parseNumericInput(draft.maxRecordsInput);
    const timeoutMs = parseNumericInput(draft.timeoutMsInput);
    const errors = validateHubCoreDraft({
      enabled: draft.enabled,
      hubCoreUrl: draft.hubCoreUrl,
      endpointPath: draft.endpointPath,
      maxRecords,
      timeoutMs,
      requireUrl: true,
      urlOptions: urlOptionsRef.current,
    });
    setValidationErrors(errors);
    if (Object.keys(errors).length > 0) {
      return undefined;
    }

    const normalizedUrl = validateHubCoreUrl(draft.hubCoreUrl, urlOptionsRef.current).normalizedUrl;
    const payload: HubCoreTestPreviewRequest = {
      enabled: draft.enabled,
      hubCoreUrl: normalizedUrl,
      authHeaderName: draft.authHeaderName,
      endpointPath: normalizeEndpointPath(draft.endpointPath),
      allowedScopes: normalizeAllowedScopes(draft.allowedScopes),
      allowedFields: parseFieldList(draft.allowedFieldsText),
      blockedFields: parseFieldList(draft.blockedFieldsText),
      maxRecords,
      timeoutMs,
      sampleQuery: draft.sampleQuery.trim() || undefined,
    };

    const trimmedApiKey = draft.apiKeyInput.trim();
    if (trimmedApiKey.length > 0) {
      payload.apiKey = trimmedApiKey;
    } else if (draft.clearApiKey) {
      payload.clearApiKey = true;
    }

    setIsTesting(true);
    setPreviewError('');
    setPreviewResult(null);

    try {
      const response = await api.testHubCorePreview(botId, payload);
      if (mountedRef.current) {
        setPreviewResult(response);
      }
      return response;
    } catch (error) {
      if (mountedRef.current) {
        setPreviewError(toErrorMessage(error, 'Kiểm tra kết nối HubCore thất bại.'));
      }
      return undefined;
    } finally {
      if (mountedRef.current) {
        setIsTesting(false);
      }
    }
  }, [api, botId, draft, isTesting]);

  return {
    savedConfig,
    draft,
    isLoading,
    isSaving,
    isTesting,
    isDirty,
    loadError,
    saveError,
    saveSuccessMessage,
    previewError,
    previewResult,
    validationErrors,
    setEnabled,
    setHubCoreUrl,
    setApiKeyInput,
    requestClearApiKey,
    cancelClearApiKey,
    setAuthHeaderName,
    setEndpointPath,
    toggleScope,
    setAllowedFieldsText,
    setBlockedFieldsText,
    applySuggestedBlockedFields,
    setMaxRecordsInput,
    setTimeoutMsInput,
    setSampleQuery,
    resetDraft,
    reloadConfig: loadConfig,
    saveConfig,
    testPreview,
  };
}

export type HubCoreController = ReturnType<typeof useHubCoreController>;
