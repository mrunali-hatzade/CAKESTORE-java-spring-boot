'use client';

import React from 'react';
import { Modal } from '@/components/ui/Modal';
import { Badge } from '@/components/ui/Badge';
import { LoadingState } from '@/components/ui/LoadingState';
import { ErrorState } from '@/components/ui/ErrorState';
import { SettlementBatchDetailDTO } from '@/types/salesLedger';

interface SettlementBatchDetailModalProps {
  isOpen: boolean;
  onClose: () => void;
  detail: SettlementBatchDetailDTO | null;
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

function getReconciliationVariant(status: string): 'success' | 'warning' | 'error' | 'default' {
  switch (status) {
    case 'MATCHED':
      return 'success';
    case 'PARTIAL':
    case 'PENDING':
      return 'warning';
    case 'DISCREPANCY':
      return 'error';
    default:
      return 'default';
  }
}

export function SettlementBatchDetailModal({
  isOpen,
  onClose,
  detail,
  isLoading,
  error,
  onRetry,
}: SettlementBatchDetailModalProps) {
  const batch = detail?.batch;

  return (
    <Modal
      isOpen={isOpen}
      onClose={onClose}
      title={batch ? `Settlement Batch · ${batch.payoutReference}` : 'Settlement Batch Details'}
    >
      {isLoading ? (
        <LoadingState message="Loading settlement details..." />
      ) : error ? (
        <ErrorState message={error} onRetry={onRetry} />
      ) : !detail || !batch ? (
        <p className="text-sm text-text-secondary py-6 text-center">No settlement details available.</p>
      ) : (
        <div className="space-y-6 text-sm">
          <div className="grid grid-cols-2 sm:grid-cols-4 gap-3 p-4 rounded-xl bg-surface-subtle border border-surface-border">
            <div>
              <p className="text-xs text-text-secondary">Channel</p>
              <p className="font-medium text-text-primary mt-0.5">{batch.sourceChannel}</p>
            </div>
            <div>
              <p className="text-xs text-text-secondary">Payout Date</p>
              <p className="font-medium text-text-primary mt-0.5">{formatDate(batch.payoutDate)}</p>
            </div>
            <div>
              <p className="text-xs text-text-secondary">Status</p>
              <div className="mt-1">
                <Badge variant={getReconciliationVariant(batch.reconciliationStatus)}>
                  {batch.reconciliationStatus}
                </Badge>
              </div>
            </div>
            <div>
              <p className="text-xs text-text-secondary">Discrepancy</p>
              <p className="font-semibold text-text-primary mt-0.5">{formatInr(batch.discrepancyAmount)}</p>
            </div>
          </div>

          <div className="grid grid-cols-2 sm:grid-cols-4 gap-3">
            <div className="p-3 rounded-lg border border-surface-border bg-white">
              <p className="text-xs text-text-secondary">Gross Payout</p>
              <p className="font-semibold text-text-primary mt-0.5">{formatInr(batch.grossPayoutAmount)}</p>
            </div>
            <div className="p-3 rounded-lg border border-surface-border bg-white">
              <p className="text-xs text-text-secondary">Platform Fee</p>
              <p className="font-semibold text-text-primary mt-0.5">{formatInr(batch.platformFeeDeducted)}</p>
            </div>
            <div className="p-3 rounded-lg border border-surface-border bg-white">
              <p className="text-xs text-text-secondary">Gateway Fee</p>
              <p className="font-semibold text-text-primary mt-0.5">{formatInr(batch.gatewayFeeDeducted)}</p>
            </div>
            <div className="p-3 rounded-lg border border-brand-plum/30 bg-brand-plum/5">
              <p className="text-xs text-brand-plum font-medium">Net Payout</p>
              <p className="font-bold text-brand-plum mt-0.5">{formatInr(batch.netPayoutAmount)}</p>
            </div>
          </div>

          {batch.notes && (
            <div className="p-3 rounded-lg bg-surface-subtle border border-surface-border">
              <p className="text-xs text-text-secondary">Notes</p>
              <p className="text-text-primary mt-0.5">{batch.notes}</p>
            </div>
          )}

          <div>
            <h4 className="text-xs font-semibold uppercase tracking-wider text-text-secondary mb-2">
              Allocated Sales ({detail.allocations.length})
            </h4>
            {detail.allocations.length === 0 ? (
              <p className="text-xs text-text-secondary py-2">No sales allocated to this batch.</p>
            ) : (
              <div className="divide-y divide-surface-border border border-surface-border rounded-lg bg-white">
                {detail.allocations.map((al) => (
                  <div key={al.allocationId} className="p-3 flex items-center justify-between gap-3">
                    <div>
                      <p className="font-medium text-text-primary">
                        Sale #{al.salesEntryId}
                        {al.externalReference ? ` · ${al.externalReference}` : ''}
                      </p>
                      <p className="text-xs text-text-secondary">
                        {al.sourceOrderId ? `Order ID #${al.sourceOrderId}` : 'External sale'}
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
