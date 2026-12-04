'use client';

import React, { useState, useEffect, useCallback, useMemo, Suspense } from 'react';
import { useSearchParams } from 'next/navigation';
import {
  RotateCcw,
  Search,
  RefreshCw,
  Plus,
  Eye,
  Clock,
  CheckCircle2,
  Banknote,
} from 'lucide-react';
import { Card } from '@/components/ui/Card';
import { Button } from '@/components/ui/Button';
import { LoadingState } from '@/components/ui/LoadingState';
import { EmptyState } from '@/components/ui/EmptyState';
import { ErrorState } from '@/components/ui/ErrorState';
import { useOwner } from '@/context/OwnerContext';
import { useToast } from '@/components/common/Toast';
import { refundsApi, getRefundErrorMessage } from '@/lib/api/refunds';
import { ordersApi } from '@/lib/api/orders';
import { OwnerRefundResponse } from '@/types/refund';
import { Order } from '@/types/order';
import { RefundStatusBadge } from '@/components/owner/RefundStatusBadge';
import { RefundDetailsModal } from '@/components/owner/RefundDetailsModal';
import { InitiateRefundModal } from '@/components/owner/InitiateRefundModal';

const STATUS_FILTERS = [
  { key: 'ALL', label: 'All Statuses' },
  { key: 'REQUESTED', label: 'Requested' },
  { key: 'APPROVED', label: 'Approved' },
  { key: 'PROCESSING', label: 'Processing' },
  { key: 'PARTIALLY_SETTLED', label: 'Partially Settled' },
  { key: 'SETTLED', label: 'Settled' },
  { key: 'REJECTED', label: 'Rejected' },
  { key: 'FAILED', label: 'Failed' },
  { key: 'CANCELLED', label: 'Cancelled' },
];

const METHOD_FILTERS = [
  { key: 'ALL', label: 'All Methods' },
  { key: 'CASH', label: 'Cash' },
  { key: 'MANUAL_UPI', label: 'Manual UPI' },
  { key: 'GATEWAY_REFUND', label: 'Gateway (Legacy)' },
];

function OwnerRefundsContent() {
  const searchParams = useSearchParams();
  const toast = useToast();
  const { registerRefreshHandler, refreshDashboard } = useOwner();

  const [refunds, setRefunds] = useState<OwnerRefundResponse[]>([]);
  const [isLoading, setIsLoading] = useState(true);
  const [errorMessage, setErrorMessage] = useState<string | null>(null);

  const [search, setSearch] = useState('');
  const [statusFilter, setStatusFilter] = useState('ALL');
  const [methodFilter, setMethodFilter] = useState('ALL');

  const [selectedRefund, setSelectedRefund] = useState<OwnerRefundResponse | null>(null);
  const [isInitiateOpen, setIsInitiateOpen] = useState(false);
  const [initiateOrderContext, setInitiateOrderContext] = useState<Order | null>(null);

  const fetchRefunds = useCallback(async (silent = false) => {
    if (!silent) setIsLoading(true);
    setErrorMessage(null);
    try {
      const data = await refundsApi.getShopRefunds();
      setRefunds(Array.isArray(data) ? data : []);
    } catch (err) {
      setErrorMessage(getRefundErrorMessage(err, 'Failed to load refund requests.'));
    } finally {
      if (!silent) setIsLoading(false);
    }
  }, []);

  useEffect(() => {
    fetchRefunds();
  }, [fetchRefunds]);

  useEffect(() => {
    const unregister = registerRefreshHandler(async () => {
      await fetchRefunds(true);
    });
    return unregister;
  }, [registerRefreshHandler, fetchRefunds]);

  useEffect(() => {
    if (!searchParams) return;
    const s = searchParams.get('search');
    if (s) setSearch(s);

    const initiateOrderId = searchParams.get('initiateOrderId');
    if (initiateOrderId) {
      ordersApi
        .getOrderDetails(Number(initiateOrderId))
        .then((ord) => {
          if (ord) {
            setInitiateOrderContext(ord);
            setIsInitiateOpen(true);
          }
        })
        .catch((err) => toast.error(getRefundErrorMessage(err)));
    }
  }, [searchParams, toast]);

  const stats = useMemo(() => {
    const requestedCount = refunds.filter((r) => r.status === 'REQUESTED').length;
    const approvedCount = refunds.filter((r) => r.status === 'APPROVED').length;
    const settledTotal = refunds
      .filter((r) => r.status === 'SETTLED')
      .reduce((sum, r) => sum + Number(r.requestedAmount || 0), 0);
    return {
      totalCount: refunds.length,
      requestedCount,
      approvedCount,
      settledTotal,
    };
  }, [refunds]);

  const filteredRefunds = useMemo(() => {
    const q = search.trim().toLowerCase();
    return refunds.filter((r) => {
      if (statusFilter !== 'ALL' && (r.status || '').toUpperCase() !== statusFilter) return false;
      if (methodFilter !== 'ALL' && (r.refundMethod || '').toUpperCase() !== methodFilter) return false;
      if (!q) return true;
      return (
        (r.refundRef || '').toLowerCase().includes(q) ||
        (r.orderNumber || '').toLowerCase().includes(q) ||
        (r.reason || '').toLowerCase().includes(q)
      );
    });
  }, [refunds, statusFilter, methodFilter, search]);

  const handleRefundUpdated = (updated: OwnerRefundResponse) => {
    setRefunds((prev) => prev.map((r) => (r.id === updated.id ? updated : r)));
    setSelectedRefund(updated);
    refreshDashboard().catch(() => {});
  };

  const handleRefundCreated = (created: OwnerRefundResponse) => {
    setRefunds((prev) => [created, ...prev.filter((r) => r.id !== created.id)]);
    refreshDashboard().catch(() => {});
  };

  return (
    <div className="space-y-6">
      {/* Header */}
      <div className="flex flex-col sm:flex-row sm:items-center sm:justify-between gap-4">
        <div>
          <h1 className="text-2xl font-bold font-serif text-owner-heading">Refund Management</h1>
          <p className="text-xs text-owner-muted mt-1">
            Review customer refund requests, approve or reject with justification, and record offline disbursements.
          </p>
        </div>
        <div className="flex items-center gap-2">
          <Button
            variant="outline"
            size="sm"
            onClick={() => fetchRefunds()}
            disabled={isLoading}
          >
            <RefreshCw className={`w-3.5 h-3.5 mr-1.5 ${isLoading ? 'animate-spin' : ''}`} />
            Refresh
          </Button>
          <Button
            variant="primary"
            size="sm"
            onClick={() => {
              setInitiateOrderContext(null);
              setIsInitiateOpen(true);
            }}
          >
            <Plus className="w-4 h-4 mr-1.5" />
            Initiate Refund
          </Button>
        </div>
      </div>

      {/* Overview Stats */}
      <div className="grid grid-cols-2 lg:grid-cols-4 gap-4">
        <Card className="p-4 border border-owner-border bg-white">
          <div className="flex items-center justify-between text-xs text-owner-muted">
            <span>Total Requests</span>
            <RotateCcw className="w-4 h-4 text-brand-plum" />
          </div>
          <p className="text-2xl font-bold text-owner-heading mt-1">{stats.totalCount}</p>
        </Card>
        <Card className="p-4 border border-owner-border bg-white">
          <div className="flex items-center justify-between text-xs text-owner-muted">
            <span>Awaiting Review</span>
            <Clock className="w-4 h-4 text-amber-600" />
          </div>
          <p className="text-2xl font-bold text-amber-700 mt-1">{stats.requestedCount}</p>
        </Card>
        <Card className="p-4 border border-owner-border bg-white">
          <div className="flex items-center justify-between text-xs text-owner-muted">
            <span>Ready to Disburse</span>
            <CheckCircle2 className="w-4 h-4 text-blue-600" />
          </div>
          <p className="text-2xl font-bold text-blue-700 mt-1">{stats.approvedCount}</p>
        </Card>
        <Card className="p-4 border border-owner-border bg-white">
          <div className="flex items-center justify-between text-xs text-owner-muted">
            <span>Settled Refunds</span>
            <Banknote className="w-4 h-4 text-emerald-600" />
          </div>
          <p className="text-2xl font-bold text-emerald-700 mt-1">
            ₹{stats.settledTotal.toLocaleString('en-IN')}
          </p>
        </Card>
      </div>

      {/* Search & Filters */}
      <Card className="p-4 border border-owner-border bg-white">
        <div className="grid grid-cols-1 md:grid-cols-3 gap-3">
          <div className="relative">
            <Search className="w-4 h-4 text-owner-muted absolute left-3 top-1/2 -translate-y-1/2 pointer-events-none" />
            <input
              type="text"
              value={search}
              onChange={(e) => setSearch(e.target.value)}
              placeholder="Search by refund ref, order # or reason..."
              aria-label="Search refunds"
              className="w-full pl-9 pr-3 py-2 text-xs rounded-xl border border-owner-border bg-owner-canvas focus:outline-none focus:ring-2 focus:ring-brand-plum/30"
            />
          </div>

          <select
            value={statusFilter}
            onChange={(e) => setStatusFilter(e.target.value)}
            aria-label="Filter by refund status"
            className="w-full px-3 py-2 text-xs rounded-xl border border-owner-border bg-owner-canvas text-owner-heading focus:outline-none focus:ring-2 focus:ring-brand-plum/30"
          >
            {STATUS_FILTERS.map((f) => (
              <option key={f.key} value={f.key}>
                {f.label}
              </option>
            ))}
          </select>

          <select
            value={methodFilter}
            onChange={(e) => setMethodFilter(e.target.value)}
            aria-label="Filter by refund method"
            className="w-full px-3 py-2 text-xs rounded-xl border border-owner-border bg-owner-canvas text-owner-heading focus:outline-none focus:ring-2 focus:ring-brand-plum/30"
          >
            {METHOD_FILTERS.map((f) => (
              <option key={f.key} value={f.key}>
                {f.label}
              </option>
            ))}
          </select>
        </div>
      </Card>

      {/* Content */}
      {isLoading ? (
        <LoadingState message="Loading refund requests..." />
      ) : errorMessage ? (
        <ErrorState
          title="Could not load refund requests"
          message={errorMessage}
          onRetry={() => fetchRefunds()}
        />
      ) : filteredRefunds.length === 0 ? (
        <EmptyState
          icon={<RotateCcw className="w-7 h-7" />}
          title={refunds.length === 0 ? 'No refund requests yet' : 'No matching refund requests'}
          description={
            refunds.length === 0
              ? 'Customer refund requests and owner-initiated refunds will appear here.'
              : 'Try clearing your search or status filter.'
          }
          action={
            refunds.length === 0 ? (
              <Button
                variant="primary"
                size="sm"
                onClick={() => {
                  setInitiateOrderContext(null);
                  setIsInitiateOpen(true);
                }}
              >
                <Plus className="w-4 h-4 mr-1.5" />
                Initiate Refund
              </Button>
            ) : undefined
          }
        />
      ) : (
        <Card className="border border-owner-border bg-white overflow-hidden">
          {/* Desktop Table */}
          <div className="hidden md:block overflow-x-auto">
            <table className="w-full text-left border-collapse">
              <thead>
                <tr className="border-b border-owner-border bg-owner-canvas/60 text-[11px] font-bold uppercase tracking-wider text-owner-muted">
                  <th className="py-3 px-4">Refund Ref</th>
                  <th className="py-3 px-4">Order</th>
                  <th className="py-3 px-4">Amount</th>
                  <th className="py-3 px-4">Method</th>
                  <th className="py-3 px-4">Status</th>
                  <th className="py-3 px-4">Reason</th>
                  <th className="py-3 px-4">Requested</th>
                  <th className="py-3 px-4 text-right">Action</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-owner-border/70 text-xs">
                {filteredRefunds.map((r) => (
                  <tr key={r.id} className="hover:bg-owner-canvas/40 transition-colors">
                    <td className="py-3.5 px-4 font-mono font-semibold text-owner-heading">
                      {r.refundRef}
                    </td>
                    <td className="py-3.5 px-4 font-semibold text-owner-heading">
                      {r.orderNumber ? `#${r.orderNumber}` : `#${r.orderId ?? '-'}`}
                    </td>
                    <td className="py-3.5 px-4 font-bold text-owner-heading">
                      ₹{Number(r.requestedAmount).toLocaleString('en-IN', {
                        minimumFractionDigits: 2,
                        maximumFractionDigits: 2,
                      })}
                    </td>
                    <td className="py-3.5 px-4 text-owner-muted">{r.refundMethod}</td>
                    <td className="py-3.5 px-4">
                      <RefundStatusBadge status={r.status} />
                    </td>
                    <td className="py-3.5 px-4 text-owner-muted max-w-[240px] truncate" title={r.reason}>
                      {r.reason}
                    </td>
                    <td className="py-3.5 px-4 text-owner-muted whitespace-nowrap">
                      {new Date(r.createdAt).toLocaleDateString('en-IN')}
                    </td>
                    <td className="py-3.5 px-4 text-right">
                      <Button
                        variant="outline"
                        size="sm"
                        onClick={() => setSelectedRefund(r)}
                        className="text-xs"
                      >
                        <Eye className="w-3.5 h-3.5 mr-1" />
                        Review
                      </Button>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>

          {/* Mobile Cards */}
          <div className="md:hidden divide-y divide-owner-border">
            {filteredRefunds.map((r) => (
              <div key={r.id} className="p-4 space-y-2.5">
                <div className="flex items-start justify-between gap-2">
                  <div>
                    <p className="font-mono text-xs font-bold text-owner-heading">{r.refundRef}</p>
                    <p className="text-[11px] text-owner-muted">
                      Order {r.orderNumber ? `#${r.orderNumber}` : `#${r.orderId ?? '-'}`} · {r.refundMethod}
                    </p>
                  </div>
                  <RefundStatusBadge status={r.status} />
                </div>
                <p className="text-sm font-bold text-owner-heading">
                  ₹{Number(r.requestedAmount).toLocaleString('en-IN', {
                    minimumFractionDigits: 2,
                    maximumFractionDigits: 2,
                  })}
                </p>
                <p className="text-xs text-owner-muted line-clamp-2">{r.reason}</p>
                <div className="flex items-center justify-between pt-1">
                  <span className="text-[11px] text-owner-muted">
                    {new Date(r.createdAt).toLocaleDateString('en-IN')}
                  </span>
                  <Button variant="outline" size="sm" onClick={() => setSelectedRefund(r)}>
                    <Eye className="w-3.5 h-3.5 mr-1" />
                    Review
                  </Button>
                </div>
              </div>
            ))}
          </div>
        </Card>
      )}

      <RefundDetailsModal
        refund={selectedRefund}
        isOpen={Boolean(selectedRefund)}
        onClose={() => setSelectedRefund(null)}
        onUpdated={handleRefundUpdated}
      />

      <InitiateRefundModal
        isOpen={isInitiateOpen}
        onClose={() => {
          setIsInitiateOpen(false);
          setInitiateOrderContext(null);
        }}
        initialOrder={initiateOrderContext}
        onCreated={handleRefundCreated}
      />
    </div>
  );
}

export default function OwnerRefundsPage() {
  return (
    <Suspense fallback={<LoadingState message="Loading refund management..." />}>
      <OwnerRefundsContent />
    </Suspense>
  );
}
