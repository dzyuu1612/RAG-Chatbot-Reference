import { useCallback, useEffect, useRef, useState } from 'react';
import { customerApi, type CustomerApi } from '../../models/customer/customerApi';
import type {
  CreateCustomerIngestionKeyRequest,
  CreateCustomerIngestionKeyResponse,
  CreateCustomerViewerTokenRequest,
  CustomerDetailView,
  CustomerIngestionKeyView,
  CustomerLeadStatus,
  CustomerPiiAuditLogView,
  CustomerStatsView,
  CustomerView,
  CustomerViewerTokenResponse,
  UpsertCustomerRequest,
} from '../../models/customer/customerTypes';

export interface CustomerFiltersState {
  q: string;
  leadStatus: string;
  sourceChannel: string;
  page: number;
  size: number;
}

export interface UseCustomerControllerOptions {
  api?: CustomerApi;
  pageSize?: number;
  onNotify?: (message: string, type?: 'success' | 'info' | 'warning') => void;
}

const DEFAULT_PAGE_SIZE = 20;

function extractErrorMessage(error: unknown, fallback: string): string {
  return error instanceof Error && error.message ? error.message : fallback;
}

export function useCustomerController(options: UseCustomerControllerOptions = {}) {
  const api = options.api ?? customerApi;
  const initialSize = options.pageSize ?? DEFAULT_PAGE_SIZE;
  const onNotifyRef = useRef(options.onNotify);
  onNotifyRef.current = options.onNotify;

  const notify = useCallback((message: string, type: 'success' | 'info' | 'warning' = 'success') => {
    onNotifyRef.current?.(message, type);
  }, []);

  const [filters, setFilters] = useState<CustomerFiltersState>({
    q: '',
    leadStatus: '',
    sourceChannel: '',
    page: 0,
    size: initialSize,
  });

  const [customers, setCustomers] = useState<CustomerView[]>([]);
  const [pageInfo, setPageInfo] = useState({
    page: 0,
    size: initialSize,
    totalElements: 0,
    totalPages: 0,
  });
  const [stats, setStats] = useState<CustomerStatsView | null>(null);

  const [loadingList, setLoadingList] = useState(true);
  const [loadingStats, setLoadingStats] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const [selectedCustomerId, setSelectedCustomerId] = useState<string | null>(null);
  const [selectedDetail, setSelectedDetail] = useState<CustomerDetailView | null>(null);
  const [loadingDetail, setLoadingDetail] = useState(false);
  const [selectedPiiAudit, setSelectedPiiAudit] = useState<CustomerPiiAuditLogView[]>([]);
  const [loadingPiiAudit, setLoadingPiiAudit] = useState(false);

  const [savingCustomer, setSavingCustomer] = useState(false);
  const [deletingCustomerId, setDeletingCustomerId] = useState<string | null>(null);
  const [purgingCustomerId, setPurgingCustomerId] = useState<string | null>(null);

  const [keys, setKeys] = useState<CustomerIngestionKeyView[]>([]);
  const [loadingKeys, setLoadingKeys] = useState(true);
  const [creatingKey, setCreatingKey] = useState(false);
  const [revokingKeyId, setRevokingKeyId] = useState<string | null>(null);
  const [newlyCreatedKey, setNewlyCreatedKey] = useState<CreateCustomerIngestionKeyResponse | null>(null);
  const [mintingViewerToken, setMintingViewerToken] = useState(false);
  const [mintedViewerToken, setMintedViewerToken] = useState<CustomerViewerTokenResponse | null>(null);

  const listSeqRef = useRef(0);
  const detailSeqRef = useRef(0);
  const mountedRef = useRef(true);

  useEffect(() => {
    mountedRef.current = true;
    return () => {
      mountedRef.current = false;
    };
  }, []);

  const fetchList = useCallback(async (activeFilters: CustomerFiltersState) => {
    const seq = ++listSeqRef.current;
    setLoadingList(true);
    setError(null);
    try {
      const response = await api.listCustomers({
        q: activeFilters.q || undefined,
        leadStatus: activeFilters.leadStatus || undefined,
        sourceChannel: activeFilters.sourceChannel || undefined,
        page: activeFilters.page,
        size: activeFilters.size,
      });
      if (!mountedRef.current || seq !== listSeqRef.current) return;
      setCustomers(response.items);
      setPageInfo({
        page: response.page ?? activeFilters.page,
        size: response.size ?? activeFilters.size,
        totalElements: response.totalElements ?? response.items.length,
        totalPages: response.totalPages ?? (response.items.length > 0 ? 1 : 0),
      });
    } catch (err) {
      if (!mountedRef.current || seq !== listSeqRef.current) return;
      const msg = extractErrorMessage(err, 'Không thể tải danh sách khách hàng.');
      setError(msg);
      notify(msg, 'warning');
    } finally {
      if (mountedRef.current && seq === listSeqRef.current) {
        setLoadingList(false);
      }
    }
  }, [api, notify]);

  const fetchStats = useCallback(async () => {
    setLoadingStats(true);
    try {
      const nextStats = await api.getCustomerStats();
      if (!mountedRef.current) return;
      setStats(nextStats);
    } catch (err) {
      if (!mountedRef.current) return;
      notify(extractErrorMessage(err, 'Không thể tải thống kê khách hàng.'), 'warning');
    } finally {
      if (mountedRef.current) setLoadingStats(false);
    }
  }, [api, notify]);

  const loadKeys = useCallback(async () => {
    setLoadingKeys(true);
    try {
      const nextKeys = await api.listIngestionKeys();
      if (!mountedRef.current) return;
      setKeys(nextKeys);
    } catch (err) {
      if (!mountedRef.current) return;
      notify(extractErrorMessage(err, 'Không thể tải danh sách khóa API & mã nhúng.'), 'warning');
    } finally {
      if (mountedRef.current) setLoadingKeys(false);
    }
  }, [api, notify]);

  useEffect(() => {
    void fetchList(filters);
  }, [fetchList, filters]);

  useEffect(() => {
    void fetchStats();
    void loadKeys();
  }, [fetchStats, loadKeys]);

  const selectCustomer = useCallback(async (id: string | null) => {
    const seq = ++detailSeqRef.current;
    setSelectedCustomerId(id);
    if (!id) {
      setSelectedDetail(null);
      setSelectedPiiAudit([]);
      setLoadingDetail(false);
      setLoadingPiiAudit(false);
      return;
    }
    setLoadingDetail(true);
    setLoadingPiiAudit(true);
    try {
      const detail = await api.getCustomerDetail(id);
      const auditLogs = typeof api.getCustomerPiiAudit === 'function'
        ? await api.getCustomerPiiAudit(id).catch(() => [])
        : [];
      if (!mountedRef.current || seq !== detailSeqRef.current) return;
      setSelectedDetail(detail);
      setSelectedPiiAudit(auditLogs);
    } catch (err) {
      if (!mountedRef.current || seq !== detailSeqRef.current) return;
      notify(extractErrorMessage(err, 'Không thể tải hồ sơ 360° của khách hàng.'), 'warning');
    } finally {
      if (mountedRef.current && seq === detailSeqRef.current) {
        setLoadingDetail(false);
        setLoadingPiiAudit(false);
      }
    }
  }, [api, notify]);

  const setSearchQuery = useCallback((q: string) => {
    setFilters(prev => ({ ...prev, q, page: 0 }));
  }, []);

  const setLeadStatusFilter = useCallback((leadStatus: string) => {
    setFilters(prev => ({ ...prev, leadStatus, page: 0 }));
  }, []);

  const setSourceChannelFilter = useCallback((sourceChannel: string) => {
    setFilters(prev => ({ ...prev, sourceChannel, page: 0 }));
  }, []);

  const setPage = useCallback((page: number) => {
    setFilters(prev => ({ ...prev, page: Math.max(0, page) }));
  }, []);

  const resetFilters = useCallback(() => {
    setFilters(prev => ({
      ...prev,
      q: '',
      leadStatus: '',
      sourceChannel: '',
      page: 0,
    }));
  }, []);

  const refreshAll = useCallback(async () => {
    await Promise.all([
      fetchList(filters),
      fetchStats(),
      loadKeys(),
      selectedCustomerId ? selectCustomer(selectedCustomerId) : Promise.resolve(),
    ]);
  }, [fetchList, fetchStats, filters, loadKeys, selectCustomer, selectedCustomerId]);

  const createCustomer = useCallback(async (payload: UpsertCustomerRequest): Promise<CustomerView | null> => {
    setSavingCustomer(true);
    try {
      const created = await api.createCustomer(payload);
      if (!mountedRef.current) return created;
      notify(`Đã tạo hồ sơ khách hàng ${created.fullName || created.email || created.id}.`, 'success');
      await Promise.all([fetchList(filters), fetchStats()]);
      return created;
    } catch (err) {
      if (mountedRef.current) {
        notify(extractErrorMessage(err, 'Không thể tạo hồ sơ khách hàng.'), 'warning');
      }
      return null;
    } finally {
      if (mountedRef.current) setSavingCustomer(false);
    }
  }, [api, fetchList, fetchStats, filters, notify]);

  const updateCustomer = useCallback(async (id: string, payload: UpsertCustomerRequest): Promise<CustomerView | null> => {
    setSavingCustomer(true);
    try {
      const updated = await api.updateCustomer(id, payload);
      if (!mountedRef.current) return updated;
      setCustomers(prev => prev.map(item => (item.id === id ? updated : item)));
      setSelectedDetail(prev => (prev && prev.customer.id === id ? { ...prev, customer: updated } : prev));
      notify('Đã cập nhật hồ sơ khách hàng.', 'success');
      void fetchStats();
      return updated;
    } catch (err) {
      if (mountedRef.current) {
        notify(extractErrorMessage(err, 'Không thể cập nhật hồ sơ khách hàng.'), 'warning');
      }
      return null;
    } finally {
      if (mountedRef.current) setSavingCustomer(false);
    }
  }, [api, fetchStats, notify]);

  const updateCustomerLeadStatus = useCallback(async (id: string, leadStatus: CustomerLeadStatus): Promise<CustomerView | null> => {
    return updateCustomer(id, { leadStatus });
  }, [updateCustomer]);

  const deleteCustomer = useCallback(async (id: string): Promise<boolean> => {
    setDeletingCustomerId(id);
    try {
      await api.deleteCustomer(id);
      if (!mountedRef.current) return true;
      if (selectedCustomerId === id) {
        setSelectedCustomerId(null);
        setSelectedDetail(null);
      }
      setCustomers(prev => prev.filter(item => item.id !== id));
      notify('Đã xóa hồ sơ khách hàng.', 'success');
      await Promise.all([fetchList(filters), fetchStats()]);
      return true;
    } catch (err) {
      if (mountedRef.current) {
        notify(extractErrorMessage(err, 'Không thể xóa hồ sơ khách hàng.'), 'warning');
      }
      return false;
    } finally {
      if (mountedRef.current) setDeletingCustomerId(null);
    }
  }, [api, fetchList, fetchStats, filters, notify, selectedCustomerId]);

  const purgeCustomer = useCallback(async (id: string): Promise<boolean> => {
    setPurgingCustomerId(id);
    try {
      await api.purgeCustomer(id);
      if (!mountedRef.current) return true;
      if (selectedCustomerId === id) {
        setSelectedCustomerId(null);
        setSelectedDetail(null);
        setSelectedPiiAudit([]);
      }
      setCustomers(prev => prev.filter(item => item.id !== id));
      notify('Đã xóa vĩnh viễn dữ liệu cá nhân theo quyền được lãng quên (PDPA/GDPR).', 'success');
      await Promise.all([fetchList(filters), fetchStats()]);
      return true;
    } catch (err) {
      if (mountedRef.current) {
        notify(extractErrorMessage(err, 'Không thể thực hiện xóa dữ liệu PDPA/GDPR.'), 'warning');
      }
      return false;
    } finally {
      if (mountedRef.current) setPurgingCustomerId(null);
    }
  }, [api, fetchList, fetchStats, filters, notify, selectedCustomerId]);

  const createIngestionKey = useCallback(async (
    payload: CreateCustomerIngestionKeyRequest,
  ): Promise<CreateCustomerIngestionKeyResponse | null> => {
    setCreatingKey(true);
    try {
      const created = await api.createIngestionKey(payload);
      if (!mountedRef.current) return created;
      setKeys(prev => [created.key, ...prev.filter(item => item.id !== created.key.id)]);
      setNewlyCreatedKey(created);
      notify(`Đã tạo khóa kết nối "${created.key.name}". Hãy sao chép API Key hiển thị một lần!`, 'success');
      return created;
    } catch (err) {
      if (mountedRef.current) {
        notify(extractErrorMessage(err, 'Không thể tạo khóa kết nối API/Embed.'), 'warning');
      }
      return null;
    } finally {
      if (mountedRef.current) setCreatingKey(false);
    }
  }, [api, notify]);

  const dismissCreatedKeyBanner = useCallback(() => {
    setNewlyCreatedKey(null);
  }, []);

  const revokeIngestionKey = useCallback(async (id: string): Promise<boolean> => {
    setRevokingKeyId(id);
    try {
      await api.deleteIngestionKey(id);
      if (!mountedRef.current) return true;
      const revoked = keys.find(item => item.id === id);
      setKeys(prev => prev.filter(item => item.id !== id));
      setNewlyCreatedKey(prev => (prev?.key.id === id ? null : prev));
      if (revoked) {
        setMintedViewerToken(prev => (prev?.embedPublicKey === revoked.embedPublicKey ? null : prev));
      }
      notify('Đã thu hồi khóa kết nối.', 'success');
      return true;
    } catch (err) {
      if (mountedRef.current) {
        notify(extractErrorMessage(err, 'Không thể thu hồi khóa kết nối.'), 'warning');
      }
      return false;
    } finally {
      if (mountedRef.current) setRevokingKeyId(null);
    }
  }, [api, keys, notify]);

  const createViewerToken = useCallback(async (
    keyId: string,
    payload: CreateCustomerViewerTokenRequest,
  ): Promise<CustomerViewerTokenResponse | null> => {
    setMintingViewerToken(true);
    try {
      const minted = await api.createViewerToken(keyId, payload);
      if (!mountedRef.current) return minted;
      setMintedViewerToken(minted);
      notify(`Đã tạo Viewer Token ngắn hạn cho khách hàng "${minted.externalId}".`, 'success');
      return minted;
    } catch (err) {
      if (mountedRef.current) {
        notify(extractErrorMessage(err, 'Không thể tạo Viewer Token ngắn hạn.'), 'warning');
      }
      return null;
    } finally {
      if (mountedRef.current) setMintingViewerToken(false);
    }
  }, [api, notify]);

  return {
    customers,
    pageInfo,
    stats,
    filters,
    loadingList,
    loadingStats,
    error,
    selectedCustomerId,
    selectedDetail,
    loadingDetail,
    selectedPiiAudit,
    loadingPiiAudit,
    savingCustomer,
    deletingCustomerId,
    purgingCustomerId,
    keys,
    loadingKeys,
    creatingKey,
    revokingKeyId,
    newlyCreatedKey,
    mintingViewerToken,
    mintedViewerToken,
    setSearchQuery,
    setLeadStatusFilter,
    setSourceChannelFilter,
    setPage,
    resetFilters,
    refreshAll,
    selectCustomer,
    createCustomer,
    updateCustomer,
    updateCustomerLeadStatus,
    deleteCustomer,
    purgeCustomer,
    loadKeys,
    createIngestionKey,
    dismissCreatedKeyBanner,
    revokeIngestionKey,
    createViewerToken,
  };
}

export type CustomerController = ReturnType<typeof useCustomerController>;
