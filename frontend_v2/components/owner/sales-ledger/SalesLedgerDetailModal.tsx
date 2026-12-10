'use client';

import React from 'react';
import { Modal } from '@/components/ui/Modal';
import { Badge } from '@/components/ui/Badge';
import { LoadingState } from '@/components/ui/LoadingState';
import { ErrorState } from '@/components/ui/ErrorState';
import { SalesEntryDetailDTO } from '@/types/salesLedger';

interface SalesLedgerDetailModalProps {
  isOpen: boolean;
  onClose: () => void;
  detail: SalesEntryDetailDTO | null;
  isLoading: boolean;
  error: string | null;
  onRetry?: () => void;
}

function formatInr(amount: number): string {
  return new Intl.NumberFormat('en-IN', {
    style: 'currency',
    currency: 'INR',
    minimumFractionDigits: 2,
    maximumFractionDigits: 2,
  }).format(amount);
}

function formatDate(iso: string): string {
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return iso;
  return d.toLocaleString('en-IN', {
    day: '2-digit',
    month: 'short',
    year: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
  });
}

function getStatusVariant(status: string): 'success' | 'warning' | 'error' | 'default' {
  switch (status) {
    case 'COMPLETED':
    case 'SETTLED':
      return 'success';
    case 'PARTIALLY_REFUNDED':
    case 'PENDING':
      return 'warning';
    case 'CANCELLED':
    case 'VOIDED':
    case 'REFUNDED':
      return 'error';
    default:
      return 'default';
  }
}

export function SalesLedgerDetailModal({
  isOpen,
  onClose,
  detail,
  isLoading,
  error,
  onRetry,
}: SalesLedgerDetailModalProps) {
  const entry = detail?.entry;

  return (
    <Modal
      isOpen={isOpen}
      onClose={onClose}
      title={
        entry
          ? `Sale #${entry.orderNumber || entry.externalReference || entry.id}`
          : 'Sale Ledger Details'
      }
    >
      {isLoading ? (
        <LoadingState message="Loading sale details..." />
      ) : error ? (
        <ErrorState message={error} onRetry={onRetry} />
      ) : !detail || !entry ? (
        <p className="text-sm text-text-secondary py-6 text-center">No sale details available.</p>
      ) : (
        <div className="space-y-6 text-sm">
          {/* Sale Info Header */}
          <div className="grid grid-cols-2 sm:grid-cols-4 gap-3 p-4 rounded-xl bg-surface-subtle border border-surface-border">
            <div>
              <p className="text-xs text-text-secondary">Channel</p>
              <p className="font-medium text-text-primary mt-0.5">{entry.sourceChannel}</p>
            </div>
            <div>
              <p className="text-xs text-text-secondary">Sale Date</p>
              <p className="font-medium text-text-primary mt-0.5">{formatDate(entry.saleDate)}</p>
            </div>
            <div>
              <p className="text-xs text-text-secondary">Order Reference</p>
              <p className="font-medium text-text-primary mt-0.5">
                {entry.orderNumber || entry.externalReference || `Entry #${entry.id}`}
              </p>
            </div>
            <div>
              <p className="text-xs text-text-secondary">Status</p>
              <div className="mt-1">
                <Badge variant={getStatusVariant(entry.status)}>{entry.status}</Badge>
              </div>
            </div>
          </div>

          {/* Financial Breakdown */}
          <div>
            <h4 className="text-xs font-semibold uppercase tracking-wider text-text-secondary mb-3">
              Financial Breakdown
            </h4>
            <div className="grid grid-cols-2 sm:grid-cols-3 gap-3">
              <div className="p-3 rounded-lg border border-surface-border bg-white">
                <p className="text-xs text-text-secondary">Gross Amount</p>
                <p className="font-semibold text-text-primary mt-0.5">{formatInr(entry.grossAmount)}</p>
              </div>
              <div className="p-3 rounded-lg border border-surface-border bg-white">
                <p className="text-xs text-text-secondary">Discounts</p>
                <p className="font-semibold text-text-primary mt-0.5">{formatInr(entry.discountAmount)}</p>
              </div>
              <div className="p-3 rounded-lg border border-surface-border bg-white">
                <p className="text-xs text-text-secondary">Refunds</p>
                <p className="font-semibold text-rose-700 mt-0.5">{formatInr(entry.refundAmount)}</p>
              </div>
              <div className="p-3 rounded-lg border border-brand-plum/30 bg-brand-plum/5">
                <p className="text-xs text-brand-plum font-medium">Net Revenue</p>
                <p className="font-bold text-brand-plum mt-0.5">{formatInr(entry.netRevenue)}</p>
              </div>
              <div className="p-3 rounded-lg border border-surface-border bg-white">
                <p className="text-xs text-text-secondary">Tax</p>
                <p className="font-semibold text-text-primary mt-0.5">
                  {entry.taxAmount === null ? (
                    <span className="text-amber-700 font-medium">Unknown (not recorded)</span>
                  ) : (
                    formatInr(entry.taxAmount)
                  )}
                </p>
              </div>
              <div className="p-3 rounded-lg border border-surface-border bg-white">
                <p className="text-xs text-text-secondary">Delivery Charge</p>
                <p className="font-semibold text-text-primary mt-0.5">{formatInr(entry.deliveryCharge)}</p>
              </div>
              <div className="p-3 rounded-lg border border-surface-border bg-white">
                <p className="text-xs text-text-secondary">Customer Collected</p>
                <p className="font-semibold text-text-primary mt-0.5">{formatInr(entry.collectedAmount)}</p>
              </div>
              <div className="p-3 rounded-lg border border-surface-border bg-white">
                <p className="text-xs text-text-secondary">Platform &amp; Gateway Fees</p>
                <p className="font-semibold text-text-primary mt-0.5">
                  {formatInr(detail.platformFeeAmount + detail.gatewayFeeAmount)}
                </p>
              </div>
              <div className="p-3 rounded-lg border border-surface-border bg-white">
                <p className="text-xs text-text-secondary">Settlement (Actual / Expected)</p>
                <p className="font-semibold text-text-primary mt-0.5">
                  {formatInr(entry.actualSettlementAmount)} / {formatInr(entry.expectedSettlementAmount)}
                </p>
                <p className="text-xs text-text-secondary mt-0.5">
                  Outstanding: {formatInr(entry.outstandingSettlementAmount)}
                </p>
              </div>
            </div>
          </div>

          {/* Collection History */}
          <div>
            <h4 className="text-xs font-semibold uppercase tracking-wider text-text-secondary mb-2">
              Customer Collection History ({detail.collections.length})
            </h4>
            {detail.collections.length === 0 ? (
              <p className="text-xs text-text-secondary py-2">No collection events recorded.</p>
            ) : (
              <div className="divide-y divide-surface-border border border-surface-border rounded-lg bg-white">
                {detail.collections.map((c) => (
                  <div key={c.transactionId} className="p-3 flex items-center justify-between gap-3">
                    <div>
                      <p className="font-medium text-text-primary">{c.paymentMethod} · {c.transactionRef}</p>
                      <p className="text-xs text-text-secondary">
                        {formatDate(c.effectiveAt)} · {c.provenance}
                      </p>
                    </div>
                    <span className="font-semibold text-emerald-700">{formatInr(c.amount)}</span>
                  </div>
                ))}
              </div>
            )}
          </div>

          {/* Refund & Adjustment History */}
          <div>
            <h4 className="text-xs font-semibold uppercase tracking-wider text-text-secondary mb-2">
              Refund &amp; Adjustment History ({detail.adjustments.length})
            </h4>
            {detail.adjustments.length === 0 ? (
              <p className="text-xs text-text-secondary py-2">No refunds or adjustments recorded.</p>
            ) : (
              <div className="divide-y divide-surface-border border border-surface-border rounded-lg bg-white">
                {detail.adjustments.map((a) => (
                  <div key={a.id} className="p-3 flex items-center justify-between gap-3">
                    <div>
                      <p className="font-medium text-text-primary">{a.adjustmentType}</p>
                      <p className="text-xs text-text-secondary">
                        {a.reason || 'No reason provided'} · {formatDate(a.createdAt)}
                      </p>
                    </div>
                    <span className="font-semibold text-rose-700">{formatInr(a.amount)}</span>
                  </div>
                ))}
              </div>
            )}
          </div>

          {/* Settlement Allocation History */}
          <div>
            <h4 className="text-xs font-semibold uppercase tracking-wider text-text-secondary mb-2">
              Bakery Settlement Allocations ({detail.settlementAllocations.length})
            </h4>
            {detail.settlementAllocations.length === 0 ? (
              <p className="text-xs text-text-secondary py-2">No settlement allocations recorded yet.</p>
            ) : (
              <div className="divide-y divide-surface-border border border-surface-border rounded-lg bg-white">
                {detail.settlementAllocations.map((al) => (
                  <div key={al.allocationId} className="p-3 flex items-center justify-between gap-3">
                    <div>
                      <p className="font-medium text-text-primary">Payout {al.payoutReference}</p>
                      <p className="text-xs text-text-secondary">
                        {formatDate(al.payoutDate)} · {al.reconciliationStatus}
                      </p>
                    </div>
                    <span className="font-semibold text-text-primary">{formatInr(al.allocatedAmount)}</span>
                  </div>
                ))}
              </div>
            )}
          </div>
        </div>
      )}
    </Modal>
  );
}
