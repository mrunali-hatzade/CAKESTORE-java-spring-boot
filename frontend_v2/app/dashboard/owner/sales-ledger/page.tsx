'use client';

import React, { useCallback, useEffect, useRef, useState } from 'react';
import {
  BookOpen,
  RefreshCw,
  Search,
  Eye,
  ChevronLeft,
  ChevronRight,
  AlertCircle,
  CheckCircle2,
} from 'lucide-react';
import { Card } from '@/components/ui/Card';
import { Button } from '@/components/ui/Button';
import { Badge } from '@/components/ui/Badge';
import { ConfirmDialog } from '@/components/ui/ConfirmDialog';
import { LoadingState } from '@/components/ui/LoadingState';
import { EmptyState } from '@/components/ui/EmptyState';
import { ErrorState } from '@/components/ui/ErrorState';
import { useToast } from '@/components/common/Toast';
import { salesLedgerApi, getSalesLedgerErrorMessage } from '@/lib/api/salesLedger';
import {
  ChannelOptionDTO,
  PageResponse,
  ReconcileOrdersResponseDTO,
  SalesEntryDetailDTO,
  SalesEntrySummaryDTO,
  SalesLedgerSummaryDTO,
  SettlementBatchDetailDTO,
  SettlementBatchSummaryDTO,
} from '@/types/salesLedger';
import { SalesLedgerDetailModal } from '@/components/owner/sales-ledger/SalesLedgerDetailModal';
import { SettlementBatchDetailModal } from '@/components/owner/sales-ledger/SettlementBatchDetailModal';

function formatInr(amount: number): string {
  return new Intl.NumberFormat('en-IN', {
    style: 'currency',
    currency: 'INR',
    minimumFractionDigits: 2,
    maximumFractionDigits: 2,
  }).format(amount);
}

function formatDateShort(iso: string): string {
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return iso;
  return d.toLocaleDateString('en-IN', {
    day: '2-digit',
    month: 'short',
    year: 'numeric',
  });
}

function getStatusVariant(status: string): 'success' | 'warning' | 'error' | 'default' {
  switch (status) {
    case 'COMPLETED':
    case 'SETTLED':
    case 'MATCHED':
      return 'success';
    case 'PARTIALLY_REFUNDED':
    case 'PENDING':
    case 'PARTIAL':
      return 'warning';
    case 'CANCELLED':
    case 'VOIDED':
    case 'REFUNDED':
    case 'DISCREPANCY':
      return 'error';
    default:
      return 'default';
  }
}

function toIsoBound(dateStr: string, endOfDay: boolean): string | undefined {
  if (!dateStr) return undefined;
  return endOfDay ? `${dateStr}T23:59:59Z` : `${dateStr}T00:00:00Z`;
}

export default function OwnerSalesLedgerPage() {
  const toast = useToast();

  // Active tab: 'ledger' | 'settlements'
  const [activeTab, setActiveTab] = useState<'ledger' | 'settlements'>('ledger');

  // Filters & sorting
  const [searchInput, setSearchInput] = useState('');
  const [searchQuery, setSearchQuery] = useState('');
  const [channel, setChannel] = useState('');
  const [status, setStatus] = useState('');
  const [fromDate, setFromDate] = useState('');
  const [toDate, setToDate] = useState('');
  const [sortBy, setSortBy] = useState<'saleDate' | 'grossAmount' | 'netRevenue' | 'id'>('saleDate');
  const [sortDir, setSortDir] = useState<'ASC' | 'DESC'>('DESC');
  const [page, setPage] = useState(0);
  const pageSize = 20;

  // Channels
  const [channels, setChannels] = useState<ChannelOptionDTO[]>([]);

  // Summary state
  const [summary, setSummary] = useState<SalesLedgerSummaryDTO | null>(null);
  const [summaryLoading, setSummaryLoading] = useState(true);
  const [summaryError, setSummaryError] = useState<string | null>(null);

  // Ledger list state
  const [ledgerPage, setLedgerPage] = useState<PageResponse<SalesEntrySummaryDTO> | null>(null);
  const [ledgerLoading, setLedgerLoading] = useState(true);
  const [ledgerError, setLedgerError] = useState<string | null>(null);

  // Settlements state
  const [settlementPage, setSettlementPage] = useState(0);
  const [settlements, setSettlements] = useState<PageResponse<SettlementBatchSummaryDTO> | null>(null);
  const [settlementsLoading, setSettlementsLoading] = useState(false);
  const [settlementsError, setSettlementsError] = useState<string | null>(null);

  // Sale detail modal
  const [selectedSaleId, setSelectedSaleId] = useState<number | null>(null);
  const [saleDetail, setSaleDetail] = useState<SalesEntryDetailDTO | null>(null);
  const [saleDetailLoading, setSaleDetailLoading] = useState(false);
  const [saleDetailError, setSaleDetailError] = useState<string | null>(null);

  // Settlement detail modal
  const [selectedBatchId, setSelectedBatchId] = useState<number | null>(null);
  const [batchDetail, setBatchDetail] = useState<SettlementBatchDetailDTO | null>(null);
  const [batchDetailLoading, setBatchDetailLoading] = useState(false);
  const [batchDetailError, setBatchDetailError] = useState<string | null>(null);

  // Reconciliation
  const [reconcileConfirmOpen, setReconcileConfirmOpen] = useState(false);
  const [isReconciling, setIsReconciling] = useState(false);
  const [reconcileResult, setReconcileResult] = useState<ReconcileOrdersResponseDTO | null>(null);

  // Stale-request guards
  const summaryReqId = useRef(0);
  const ledgerReqId = useRef(0);
  const settlementsReqId = useRef(0);

  // Load supported channels once
  useEffect(() => {
    let active = true;
    salesLedgerApi
      .getChannels()
      .then((res) => {
        if (active) setChannels(res);
      })
      .catch(() => {
        // Non-fatal: channel dropdown falls back to All Channels
      });
    return () => {
      active = false;
    };
  }, []);

  const fetchSummary = useCallback(async () => {
    const reqId = ++summaryReqId.current;
    setSummaryLoading(true);
    setSummaryError(null);
    try {
      const data = await salesLedgerApi.getSummary({
        channel: channel || undefined,
        from: toIsoBound(fromDate, false),
        to: toIsoBound(toDate, true),
      });
      if (reqId === summaryReqId.current) {
        setSummary(data);
      }
    } catch (err) {
      if (reqId === summaryReqId.current) {
        setSummaryError(getSalesLedgerErrorMessage(err, 'Failed to load sales summary.'));
      }
    } finally {
      if (reqId === summaryReqId.current) {
        setSummaryLoading(false);
      }
    }
  }, [channel, fromDate, toDate]);

  const fetchLedger = useCallback(async () => {
    const reqId = ++ledgerReqId.current;
    setLedgerLoading(true);
    setLedgerError(null);
    try {
      const data = await salesLedgerApi.listEntries({
        page,
        size: pageSize,
        sortBy,
        sortDir,
        channel: channel || undefined,
        status: status || undefined,
        from: toIsoBound(fromDate, false),
        to: toIsoBound(toDate, true),
        search: searchQuery || undefined,
      });
      if (reqId === ledgerReqId.current) {
        setLedgerPage(data);
      }
    } catch (err) {
      if (reqId === ledgerReqId.current) {
        setLedgerError(getSalesLedgerErrorMessage(err, 'Failed to load sales ledger entries.'));
      }
    } finally {
      if (reqId === ledgerReqId.current) {
        setLedgerLoading(false);
      }
    }
  }, [page, pageSize, sortBy, sortDir, channel, status, fromDate, toDate, searchQuery]);

  const fetchSettlements = useCallback(async () => {
    const reqId = ++settlementsReqId.current;
    setSettlementsLoading(true);
    setSettlementsError(null);
    try {
      const data = await salesLedgerApi.listSettlements(settlementPage, pageSize);
      if (reqId === settlementsReqId.current) {
        setSettlements(data);
      }
    } catch (err) {
      if (reqId === settlementsReqId.current) {
        setSettlementsError(getSalesLedgerErrorMessage(err, 'Failed to load settlement batches.'));
      }
    } finally {
      if (reqId === settlementsReqId.current) {
        setSettlementsLoading(false);
      }
    }
  }, [settlementPage, pageSize]);

  useEffect(() => {
    fetchSummary();
  }, [fetchSummary]);

  useEffect(() => {
    fetchLedger();
  }, [fetchLedger]);

  useEffect(() => {
    if (activeTab === 'settlements') {
      fetchSettlements();
    }
  }, [activeTab, fetchSettlements]);

  const openSaleDetail = async (id: number) => {
    setSelectedSaleId(id);
    setSaleDetail(null);
    setSaleDetailError(null);
    setSaleDetailLoading(true);
    try {
      const data = await salesLedgerApi.getEntryDetail(id);
      setSaleDetail(data);
    } catch (err) {
      setSaleDetailError(getSalesLedgerErrorMessage(err, 'Failed to load sale details.'));
    } finally {
      setSaleDetailLoading(false);
    }
  };

  const openBatchDetail = async (id: number) => {
    setSelectedBatchId(id);
    setBatchDetail(null);
    setBatchDetailError(null);
    setBatchDetailLoading(true);
    try {
      const data = await salesLedgerApi.getSettlementDetail(id);
      setBatchDetail(data);
    } catch (err) {
      setBatchDetailError(getSalesLedgerErrorMessage(err, 'Failed to load settlement batch details.'));
    } finally {
      setBatchDetailLoading(false);
    }
  };

  const handleReconcileOrders = async () => {
    if (isReconciling) return;
    setIsReconciling(true);
    setReconcileConfirmOpen(false);
    try {
      const res = await salesLedgerApi.reconcileOrders();
      setReconcileResult(res);
      const msg = `Reconciliation complete: ${res.processed} processed, ${res.skipped} skipped, ${res.failed} failed.`;
      if (res.failed > 0) {
        toast?.error(msg);
      } else {
        toast?.success(msg);
      }
      await Promise.all([fetchSummary(), fetchLedger()]);
    } catch (err) {
      toast?.error(getSalesLedgerErrorMessage(err, 'Order reconciliation failed.'));
    } finally {
      setIsReconciling(false);
    }
  };

  const handleSearchSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    setPage(0);
    setSearchQuery(searchInput.trim());
  };

  const handleResetFilters = () => {
    setSearchInput('');
    setSearchQuery('');
    setChannel('');
    setStatus('');
    setFromDate('');
    setToDate('');
    setSortBy('saleDate');
    setSortDir('DESC');
    setPage(0);
  };

  return (
    <div className="space-y-6">
      {/* Page Header */}
      <div className="flex flex-col sm:flex-row sm:items-center sm:justify-between gap-4">
        <div>
          <h1 className="text-2xl font-bold text-text-primary flex items-center gap-2">
            <BookOpen className="w-6 h-6 text-brand-plum" />
            Sales Ledger
          </h1>
          <p className="text-sm text-text-secondary mt-1">
            Unified revenue, customer collections, refunds, and bakery settlement tracking.
          </p>
        </div>
        <div className="flex items-center gap-2">
          <Button
            variant="secondary"
            size="sm"
            onClick={() => setReconcileConfirmOpen(true)}
            disabled={isReconciling}
          >
            <RefreshCw className={`w-4 h-4 mr-1.5 ${isReconciling ? 'animate-spin' : ''}`} />
            {isReconciling ? 'Reconciling...' : 'Reconcile Orders'}
          </Button>
        </div>
      </div>

      {/* Reconciliation Result Banner */}
      {reconcileResult && (
        <div
          role="status"
          className="p-4 rounded-xl border border-surface-border bg-white flex flex-col sm:flex-row sm:items-center justify-between gap-3"
        >
          <div className="flex items-start gap-2.5">
            {reconcileResult.failed > 0 ? (
              <AlertCircle className="w-5 h-5 text-amber-600 shrink-0 mt-0.5" />
            ) : (
              <CheckCircle2 className="w-5 h-5 text-emerald-600 shrink-0 mt-0.5" />
            )}
            <div className="text-sm">
              <p className="font-medium text-text-primary">
                Order Reconciliation Result: {reconcileResult.processed} processed ·{' '}
                {reconcileResult.skipped} skipped · {reconcileResult.failed} failed
              </p>
              {reconcileResult.errors.length > 0 && (
                <p className="text-xs text-rose-700 mt-1">
                  {reconcileResult.errors.slice(0, 3).join('; ')}
                </p>
              )}
            </div>
          </div>
          <button
            type="button"
            onClick={() => setReconcileResult(null)}
            className="text-xs text-text-secondary hover:text-text-primary self-end sm:self-center"
          >
            Dismiss
          </button>
        </div>
      )}

      {/* Sales Overview KPIs */}
      <section aria-label="Sales Overview">
        {summaryLoading ? (
          <LoadingState message="Loading financial overview..." />
        ) : summaryError ? (
          <ErrorState message={summaryError} onRetry={fetchSummary} />
        ) : summary ? (
          <div className="space-y-4">
            {/* Primary & Core Revenue Row */}
            <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-4">
              <Card className="p-5 border-brand-plum/30 bg-brand-plum/5">
                <p className="text-xs font-semibold uppercase tracking-wider text-brand-plum">
                  Net Revenue (Primary)
                </p>
                <p className="text-2xl font-bold text-brand-plum mt-1.5">
                  {formatInr(summary.netRevenue)}
                </p>
                <p className="text-xs text-text-secondary mt-1">
                  Across {summary.entryCount} {summary.entryCount === 1 ? 'sale' : 'sales'}
                </p>
              </Card>

              <Card className="p-5">
                <p className="text-xs font-medium text-text-secondary">Gross Sales</p>
                <p className="text-xl font-bold text-text-primary mt-1.5">
                  {formatInr(summary.grossSales)}
                </p>
                <p className="text-xs text-text-secondary mt-1">
                  Discounts: {formatInr(summary.discounts)}
                </p>
              </Card>

              <Card className="p-5">
                <p className="text-xs font-medium text-text-secondary">Refunds</p>
                <p className="text-xl font-bold text-rose-700 mt-1.5">
                  {formatInr(summary.refunds)}
                </p>
                <p className="text-xs text-text-secondary mt-1">
                  Customer Collections: {formatInr(summary.customerCollections)}
                </p>
              </Card>

              <Card className="p-5">
                <p className="text-xs font-medium text-text-secondary">Tax</p>
                <p className="text-xl font-bold text-text-primary mt-1.5">
                  {summary.unknownTaxCount > 0 && summary.knownTaxTotal === 0
                    ? 'Unknown'
                    : formatInr(summary.knownTaxTotal)}
                </p>
                <p className="text-xs text-text-secondary mt-1">
                  {summary.unknownTaxCount > 0
                    ? `${summary.unknownTaxCount} ${summary.unknownTaxCount === 1 ? 'entry' : 'entries'} with unknown tax`
                    : 'All entries have recorded tax'}
                </p>
              </Card>
            </div>

            {/* Settlement & Fee Breakdown Row */}
            <div className="grid grid-cols-2 sm:grid-cols-3 lg:grid-cols-6 gap-3">
              <Card className="p-4">
                <p className="text-xs text-text-secondary">Expected Settlement</p>
                <p className="text-base font-semibold text-text-primary mt-1">
                  {formatInr(summary.expectedSettlement)}
                </p>
              </Card>
              <Card className="p-4">
                <p className="text-xs text-text-secondary">Actual Settlement</p>
                <p className="text-base font-semibold text-emerald-700 mt-1">
                  {formatInr(summary.actualSettlement)}
                </p>
              </Card>
              <Card className="p-4">
                <p className="text-xs text-text-secondary">Outstanding Settlement</p>
                <p className="text-base font-semibold text-amber-700 mt-1">
                  {formatInr(summary.outstandingSettlement)}
                </p>
              </Card>
              <Card className="p-4">
                <p className="text-xs text-text-secondary">Delivery Charges</p>
                <p className="text-base font-semibold text-text-primary mt-1">
                  {formatInr(summary.deliveryCharges)}
                </p>
              </Card>
              <Card className="p-4">
                <p className="text-xs text-text-secondary">Platform Fees</p>
                <p className="text-base font-semibold text-text-primary mt-1">
                  {formatInr(summary.platformFees)}
                </p>
              </Card>
              <Card className="p-4">
                <p className="text-xs text-text-secondary">Gateway Fees</p>
                <p className="text-base font-semibold text-text-primary mt-1">
                  {formatInr(summary.gatewayFees)}
                </p>
              </Card>
            </div>
          </div>
        ) : null}
      </section>

      {/* Tabs */}
      <div className="border-b border-surface-border flex gap-6" role="tablist">
        <button
          type="button"
          role="tab"
          aria-selected={activeTab === 'ledger'}
          onClick={() => setActiveTab('ledger')}
          className={`pb-3 text-sm font-medium border-b-2 transition-colors ${
            activeTab === 'ledger'
              ? 'border-brand-plum text-brand-plum'
              : 'border-transparent text-text-secondary hover:text-text-primary'
          }`}
        >
          Sales Ledger
        </button>
        <button
          type="button"
          role="tab"
          aria-selected={activeTab === 'settlements'}
          onClick={() => setActiveTab('settlements')}
          className={`pb-3 text-sm font-medium border-b-2 transition-colors ${
            activeTab === 'settlements'
              ? 'border-brand-plum text-brand-plum'
              : 'border-transparent text-text-secondary hover:text-text-primary'
          }`}
        >
          Settlements
        </button>
      </div>

      {activeTab === 'ledger' ? (
        <div className="space-y-4">
          {/* Filters */}
          <Card className="p-4">
            <form onSubmit={handleSearchSubmit} className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-6 gap-3">
              <div className="lg:col-span-2 relative">
                <Search className="w-4 h-4 text-text-secondary absolute left-3 top-1/2 -translate-y-1/2" />
                <input
                  type="text"
                  aria-label="Search reference or order number"
                  placeholder="Search order # or reference..."
                  value={searchInput}
                  onChange={(e) => setSearchInput(e.target.value)}
                  className="w-full pl-9 pr-3 py-2 text-sm border border-surface-border rounded-lg bg-white text-text-primary focus:outline-none focus:ring-2 focus:ring-brand-plum/30"
                />
              </div>

              <select
                aria-label="Filter by channel"
                value={channel}
                onChange={(e) => {
                  setChannel(e.target.value);
                  setPage(0);
                }}
                className="px-3 py-2 text-sm border border-surface-border rounded-lg bg-white text-text-primary"
              >
                <option value="">All Channels</option>
                {channels.map((ch) => (
                  <option key={ch.code} value={ch.code}>
                    {ch.label}
                  </option>
                ))}
              </select>

              <select
                aria-label="Filter by status"
                value={status}
                onChange={(e) => {
                  setStatus(e.target.value);
                  setPage(0);
                }}
                className="px-3 py-2 text-sm border border-surface-border rounded-lg bg-white text-text-primary"
              >
                <option value="">All Statuses</option>
                <option value="COMPLETED">COMPLETED</option>
                <option value="PENDING">PENDING</option>
                <option value="PARTIALLY_REFUNDED">PARTIALLY_REFUNDED</option>
                <option value="REFUNDED">REFUNDED</option>
                <option value="CANCELLED">CANCELLED</option>
                <option value="VOIDED">VOIDED</option>
              </select>

              <input
                type="date"
                aria-label="From date"
                value={fromDate}
                onChange={(e) => {
                  setFromDate(e.target.value);
                  setPage(0);
                }}
                className="px-3 py-2 text-sm border border-surface-border rounded-lg bg-white text-text-primary"
              />

              <input
                type="date"
                aria-label="To date"
                value={toDate}
                onChange={(e) => {
                  setToDate(e.target.value);
                  setPage(0);
                }}
                className="px-3 py-2 text-sm border border-surface-border rounded-lg bg-white text-text-primary"
              />

              <div className="lg:col-span-6 flex flex-wrap items-center justify-between gap-3 pt-1">
                <div className="flex items-center gap-2 text-xs text-text-secondary">
                  <span>Sort by:</span>
                  <select
                    aria-label="Sort field"
                    value={sortBy}
                    onChange={(e) => {
                      setSortBy(e.target.value as 'saleDate' | 'grossAmount' | 'netRevenue' | 'id');
                      setPage(0);
                    }}
                    className="px-2 py-1 border border-surface-border rounded bg-white text-text-primary"
                  >
                    <option value="saleDate">Sale Date</option>
                    <option value="netRevenue">Net Revenue</option>
                    <option value="grossAmount">Gross Amount</option>
                    <option value="id">Entry ID</option>
                  </select>
                  <select
                    aria-label="Sort direction"
                    value={sortDir}
                    onChange={(e) => {
                      setSortDir(e.target.value as 'ASC' | 'DESC');
                      setPage(0);
                    }}
                    className="px-2 py-1 border border-surface-border rounded bg-white text-text-primary"
                  >
                    <option value="DESC">Descending</option>
                    <option value="ASC">Ascending</option>
                  </select>
                  {status && (
                    <span className="text-amber-700 ml-2">
                      Note: Overview KPI cards reflect date and channel filters only (not table status).
                    </span>
                  )}
                </div>
                <div className="flex items-center gap-2">
                  <Button type="submit" size="sm" variant="primary">
                    Search
                  </Button>
                  <Button type="button" size="sm" variant="ghost" onClick={handleResetFilters}>
                    Reset
                  </Button>
                </div>
              </div>
            </form>
          </Card>

          {/* Ledger Table / Mobile Cards */}
          {ledgerLoading ? (
            <LoadingState message="Loading sales ledger..." />
          ) : ledgerError ? (
            <ErrorState message={ledgerError} onRetry={fetchLedger} />
          ) : !ledgerPage || ledgerPage.content.length === 0 ? (
            <EmptyState
              title="No sales entries found"
              description="Try adjusting your date range, channel, or search filters, or reconcile existing orders."
            />
          ) : (
            <>
              {/* Desktop & Tablet Table */}
              <div className="hidden md:block overflow-x-auto bg-white border border-surface-border rounded-xl">
                <table className="w-full text-left border-collapse text-sm">
                  <thead>
                    <tr className="border-b border-surface-border bg-surface-subtle text-xs font-semibold text-text-secondary">
                      <th className="py-3 px-4">Date</th>
                      <th className="py-3 px-4">Reference</th>
                      <th className="py-3 px-4">Channel</th>
                      <th className="py-3 px-4 text-right">Gross</th>
                      <th className="py-3 px-4 text-right">Discount</th>
                      <th className="py-3 px-4 text-right">Refund</th>
                      <th className="py-3 px-4 text-right">Net Revenue</th>
                      <th className="py-3 px-4 text-right">Collected</th>
                      <th className="py-3 px-4 text-right">Expected / Actual Sett.</th>
                      <th className="py-3 px-4 text-right">Outstanding</th>
                      <th className="py-3 px-4">Status</th>
                      <th className="py-3 px-4 text-right">Action</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-surface-border">
                    {ledgerPage.content.map((row) => (
                      <tr key={row.id} className="hover:bg-surface-subtle/50">
                        <td className="py-3 px-4 whitespace-nowrap text-text-secondary">
                          {formatDateShort(row.saleDate)}
                        </td>
                        <td className="py-3 px-4 font-medium text-text-primary">
                          {row.orderNumber || row.externalReference || `#${row.id}`}
                        </td>
                        <td className="py-3 px-4 text-text-secondary">{row.sourceChannel}</td>
                        <td className="py-3 px-4 text-right">{formatInr(row.grossAmount)}</td>
                        <td className="py-3 px-4 text-right">{formatInr(row.discountAmount)}</td>
                        <td className="py-3 px-4 text-right text-rose-700">{formatInr(row.refundAmount)}</td>
                        <td className="py-3 px-4 text-right font-semibold text-brand-plum">
                          {formatInr(row.netRevenue)}
                        </td>
                        <td className="py-3 px-4 text-right">{formatInr(row.collectedAmount)}</td>
                        <td className="py-3 px-4 text-right whitespace-nowrap">
                          {formatInr(row.expectedSettlementAmount)} / {formatInr(row.actualSettlementAmount)}
                        </td>
                        <td className="py-3 px-4 text-right">{formatInr(row.outstandingSettlementAmount)}</td>
                        <td className="py-3 px-4">
                          <Badge variant={getStatusVariant(row.status)}>{row.status}</Badge>
                        </td>
                        <td className="py-3 px-4 text-right">
                          <Button
                            size="sm"
                            variant="ghost"
                            aria-label={`View sale ${row.orderNumber || row.id}`}
                            onClick={() => openSaleDetail(row.id)}
                          >
                            <Eye className="w-4 h-4" />
                          </Button>
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>

              {/* Mobile Stacked Cards */}
              <div className="md:hidden space-y-3" data-testid="ledger-mobile-cards">
                {ledgerPage.content.map((row) => (
                  <Card key={row.id} className="p-4 space-y-3">
                    <div className="flex items-start justify-between gap-2">
                      <div>
                        <p className="font-semibold text-text-primary">
                          {row.orderNumber || row.externalReference || `#${row.id}`}
                        </p>
                        <p className="text-xs text-text-secondary">
                          {formatDateShort(row.saleDate)} · {row.sourceChannel}
                        </p>
                      </div>
                      <Badge variant={getStatusVariant(row.status)}>{row.status}</Badge>
                    </div>
                    <div className="grid grid-cols-2 gap-2 text-xs">
                      <div>
                        <span className="text-text-secondary">Net Revenue: </span>
                        <span className="font-semibold text-brand-plum">{formatInr(row.netRevenue)}</span>
                      </div>
                      <div>
                        <span className="text-text-secondary">Gross: </span>
                        <span className="font-medium">{formatInr(row.grossAmount)}</span>
                      </div>
                      <div>
                        <span className="text-text-secondary">Collected: </span>
                        <span className="font-medium">{formatInr(row.collectedAmount)}</span>
                      </div>
                      <div>
                        <span className="text-text-secondary">Outstanding: </span>
                        <span className="font-medium">{formatInr(row.outstandingSettlementAmount)}</span>
                      </div>
                    </div>
                    <Button
                      size="sm"
                      variant="secondary"
                      className="w-full"
                      onClick={() => openSaleDetail(row.id)}
                    >
                      View Details
                    </Button>
                  </Card>
                ))}
              </div>

              {/* Pagination */}
              <div className="flex items-center justify-between pt-2">
                <p className="text-xs text-text-secondary">
                  Page {ledgerPage.number + 1} of {Math.max(1, ledgerPage.totalPages)} ({ledgerPage.totalElements} total)
                </p>
                <div className="flex items-center gap-2">
                  <Button
                    size="sm"
                    variant="secondary"
                    disabled={ledgerPage.first}
                    onClick={() => setPage((p) => Math.max(0, p - 1))}
                  >
                    <ChevronLeft className="w-4 h-4 mr-1" />
                    Previous
                  </Button>
                  <Button
                    size="sm"
                    variant="secondary"
                    disabled={ledgerPage.last}
                    onClick={() => setPage((p) => p + 1)}
                  >
                    Next
                    <ChevronRight className="w-4 h-4 ml-1" />
                  </Button>
                </div>
              </div>
            </>
          )}
        </div>
      ) : (
        /* Settlements Tab */
        <div className="space-y-4">
          {settlementsLoading ? (
            <LoadingState message="Loading settlement batches..." />
          ) : settlementsError ? (
            <ErrorState message={settlementsError} onRetry={fetchSettlements} />
          ) : !settlements || settlements.content.length === 0 ? (
            <EmptyState
              title="No settlement batches found"
              description="Settlement batches will appear here once payouts are recorded for your bakery."
            />
          ) : (
            <>
              <div className="hidden md:block overflow-x-auto bg-white border border-surface-border rounded-xl">
                <table className="w-full text-left border-collapse text-sm">
                  <thead>
                    <tr className="border-b border-surface-border bg-surface-subtle text-xs font-semibold text-text-secondary">
                      <th className="py-3 px-4">Payout Reference</th>
                      <th className="py-3 px-4">Channel</th>
                      <th className="py-3 px-4">Payout Date</th>
                      <th className="py-3 px-4 text-right">Gross Payout</th>
                      <th className="py-3 px-4 text-right">Fees</th>
                      <th className="py-3 px-4 text-right">Net Payout</th>
                      <th className="py-3 px-4 text-right">Discrepancy</th>
                      <th className="py-3 px-4">Status</th>
                      <th className="py-3 px-4 text-right">Action</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-surface-border">
                    {settlements.content.map((b) => (
                      <tr key={b.id} className="hover:bg-surface-subtle/50">
                        <td className="py-3 px-4 font-medium text-text-primary">{b.payoutReference}</td>
                        <td className="py-3 px-4 text-text-secondary">{b.sourceChannel}</td>
                        <td className="py-3 px-4 text-text-secondary">{formatDateShort(b.payoutDate)}</td>
                        <td className="py-3 px-4 text-right">{formatInr(b.grossPayoutAmount)}</td>
                        <td className="py-3 px-4 text-right">
                          {formatInr(b.platformFeeDeducted + b.gatewayFeeDeducted)}
                        </td>
                        <td className="py-3 px-4 text-right font-semibold text-brand-plum">
                          {formatInr(b.netPayoutAmount)}
                        </td>
                        <td className="py-3 px-4 text-right">{formatInr(b.discrepancyAmount)}</td>
                        <td className="py-3 px-4">
                          <Badge variant={getStatusVariant(b.reconciliationStatus)}>
                            {b.reconciliationStatus}
                          </Badge>
                        </td>
                        <td className="py-3 px-4 text-right">
                          <Button
                            size="sm"
                            variant="ghost"
                            aria-label={`View settlement ${b.payoutReference}`}
                            onClick={() => openBatchDetail(b.id)}
                          >
                            <Eye className="w-4 h-4" />
                          </Button>
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>

              {/* Mobile Settlement Cards */}
              <div className="md:hidden space-y-3">
                {settlements.content.map((b) => (
                  <Card key={b.id} className="p-4 space-y-2">
                    <div className="flex items-start justify-between gap-2">
                      <div>
                        <p className="font-semibold text-text-primary">{b.payoutReference}</p>
                        <p className="text-xs text-text-secondary">
                          {formatDateShort(b.payoutDate)} · {b.sourceChannel}
                        </p>
                      </div>
                      <Badge variant={getStatusVariant(b.reconciliationStatus)}>
                        {b.reconciliationStatus}
                      </Badge>
                    </div>
                    <div className="grid grid-cols-2 gap-2 text-xs">
                      <div>
                        <span className="text-text-secondary">Net Payout: </span>
                        <span className="font-semibold text-brand-plum">{formatInr(b.netPayoutAmount)}</span>
                      </div>
                      <div>
                        <span className="text-text-secondary">Discrepancy: </span>
                        <span className="font-medium">{formatInr(b.discrepancyAmount)}</span>
                      </div>
                    </div>
                    <Button
                      size="sm"
                      variant="secondary"
                      className="w-full"
                      onClick={() => openBatchDetail(b.id)}
                    >
                      View Batch Details
                    </Button>
                  </Card>
                ))}
              </div>

              <div className="flex items-center justify-between pt-2">
                <p className="text-xs text-text-secondary">
                  Page {settlements.number + 1} of {Math.max(1, settlements.totalPages)} ({settlements.totalElements} total)
                </p>
                <div className="flex items-center gap-2">
                  <Button
                    size="sm"
                    variant="secondary"
                    disabled={settlements.first}
                    onClick={() => setSettlementPage((p) => Math.max(0, p - 1))}
                  >
                    <ChevronLeft className="w-4 h-4 mr-1" />
                    Previous
                  </Button>
                  <Button
                    size="sm"
                    variant="secondary"
                    disabled={settlements.last}
                    onClick={() => setSettlementPage((p) => p + 1)}
                  >
                    Next
                    <ChevronRight className="w-4 h-4 ml-1" />
                  </Button>
                </div>
              </div>
            </>
          )}
        </div>
      )}

      {/* Detail Modals */}
      <SalesLedgerDetailModal
        isOpen={selectedSaleId !== null}
        onClose={() => setSelectedSaleId(null)}
        detail={saleDetail}
        isLoading={saleDetailLoading}
        error={saleDetailError}
        onRetry={selectedSaleId !== null ? () => openSaleDetail(selectedSaleId) : undefined}
      />

      <SettlementBatchDetailModal
        isOpen={selectedBatchId !== null}
        onClose={() => setSelectedBatchId(null)}
        detail={batchDetail}
        isLoading={batchDetailLoading}
        error={batchDetailError}
        onRetry={selectedBatchId !== null ? () => openBatchDetail(selectedBatchId) : undefined}
      />

      {/* Reconcile Confirmation */}
      <ConfirmDialog
        isOpen={reconcileConfirmOpen}
        onClose={() => setReconcileConfirmOpen(false)}
        onConfirm={handleReconcileOrders}
        title="Reconcile Bakery Orders"
        description="This will idempotently sync any unreconciled CakeStore orders into your Sales Ledger without duplicating existing entries. Continue?"
      />
    </div>
  );
}
