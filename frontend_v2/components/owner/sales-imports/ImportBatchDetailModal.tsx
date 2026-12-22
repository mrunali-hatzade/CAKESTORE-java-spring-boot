'use client';

import React from 'react';
import { Modal } from '@/components/ui/Modal';
import { Badge } from '@/components/ui/Badge';
import { LoadingState } from '@/components/ui/LoadingState';
import { ErrorState } from '@/components/ui/ErrorState';
import {
  ImportBatchDetailResponse,
  SalesImportBatchStatus,
  SalesImportRowStatus,
} from '@/types/externalSalesImport';

interface ImportBatchDetailModalProps {
  isOpen: boolean;
  onClose: () => void;
  detail: ImportBatchDetailResponse | null;
  loading: boolean;
  error: string | null;
  onRetry?: () => void;
}

function formatInr(amount: number | null | undefined): string {
  if (typeof amount !== 'number' || Number.isNaN(amount)) return '—';
  return new Intl.NumberFormat('en-IN', {
    style: 'currency',
    currency: 'INR',
    minimumFractionDigits: 2,
    maximumFractionDigits: 2,
  }).format(amount);
}

function formatDateTime(iso: string | null | undefined): string {
  if (!iso) return '—';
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

function getBatchVariant(status: SalesImportBatchStatus): 'success' | 'warning' | 'error' | 'default' {
  switch (status) {
    case 'COMPLETED':
      return 'success';
    case 'PARTIAL_SUCCESS':
    case 'PREVIEW':
    case 'CONFIRMING':
      return 'warning';
    case 'FAILED':
    case 'EXPIRED':
      return 'error';
    default:
      return 'default';
  }
}

function getRowVariant(status: SalesImportRowStatus): 'success' | 'warning' | 'error' | 'default' {
  switch (status) {
    case 'VALID':
    case 'IMPORTED':
      return 'success';
    case 'DUPLICATE_IN_FILE':
    case 'DUPLICATE_EXISTING':
    case 'SKIPPED':
      return 'warning';
    case 'INVALID':
    case 'FAILED':
      return 'error';
    default:
      return 'default';
  }
}

export function ImportBatchDetailModal({
  isOpen,
  onClose,
  detail,
  loading,
  error,
  onRetry,
}: ImportBatchDetailModalProps) {
  const batch = detail?.batch;
  const isRefund = batch?.importType === 'REFUNDS';

  return (
    <Modal
      isOpen={isOpen}
      onClose={onClose}
      title={batch ? `Import Batch #${batch.batchId}` : 'Import Batch Details'}
      description={batch ? `${batch.importType} • ${batch.sourceChannel} • ${batch.fileName}` : undefined}
      maxWidth="2xl"
    >
      {loading ? (
        <div className="py-8">
          <LoadingState message="Loading import batch details..." />
        </div>
      ) : error ? (
        <ErrorState title="Failed to load batch details" message={error} onRetry={onRetry} />
      ) : !detail || !batch ? null : (
        <div className="space-y-4 text-xs">
          <div className="flex flex-wrap items-center justify-between gap-2 p-3.5 rounded-xl bg-owner-canvas border border-owner-border">
            <div className="flex flex-wrap items-center gap-2">
              <Badge variant={getBatchVariant(batch.status)} size="sm">{batch.status}</Badge>
              <Badge variant="default" size="sm">{batch.importType}</Badge>
              <Badge variant="default" size="sm">{batch.sourceChannel}</Badge>
            </div>
            <div className="text-[11px] text-owner-muted">
              Created: <strong className="text-owner-heading">{formatDateTime(batch.createdAt)}</strong>
              {batch.confirmedAt && (
                <>
                  {' '}• Confirmed: <strong className="text-owner-heading">{formatDateTime(batch.confirmedAt)}</strong>
                </>
              )}
            </div>
          </div>

          <div className="grid grid-cols-2 sm:grid-cols-4 gap-3">
            <div className="p-2.5 rounded-xl bg-owner-canvas border border-owner-border">
              <p className="text-owner-muted">Total</p>
              <p className="font-bold text-base text-owner-heading">{batch.totalRows}</p>
            </div>
            <div className="p-2.5 rounded-xl bg-emerald-50 border border-emerald-200">
              <p className="text-emerald-700">Imported</p>
              <p className="font-bold text-base text-emerald-900">{batch.importedRows}</p>
            </div>
            <div className="p-2.5 rounded-xl bg-amber-50 border border-amber-200">
              <p className="text-amber-700">Skipped / Dup</p>
              <p className="font-bold text-base text-amber-900">{batch.skippedRows}</p>
            </div>
            <div className="p-2.5 rounded-xl bg-rose-50 border border-rose-200">
              <p className="text-rose-700">Failed</p>
              <p className="font-bold text-base text-rose-900">{batch.failedRows}</p>
            </div>
          </div>

          <div className="overflow-x-auto border border-owner-border rounded-xl">
            <table className="w-full text-left text-xs">
              <thead className="bg-owner-canvas text-owner-muted border-b border-owner-border uppercase tracking-wider font-semibold">
                <tr>
                  <th className="py-2 px-3">Row #</th>
                  <th className="py-2 px-3">External Ref</th>
                  {isRefund && <th className="py-2 px-3">Refund Ref</th>}
                  <th className="py-2 px-3">Status</th>
                  <th className="py-2 px-3 text-right">{isRefund ? 'Refund' : 'Gross / Collected'}</th>
                  <th className="py-2 px-3">Ledger Ref</th>
                  <th className="py-2 px-3">Details / Error</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-owner-border">
                {detail.rows.map((r) => (
                  <tr key={r.rowNumber}>
                    <td className="py-2 px-3 font-mono">{r.rowNumber}</td>
                    <td className="py-2 px-3 font-mono font-medium text-owner-heading">
                      {r.externalReference || '—'}
                    </td>
                    {isRefund && (
                      <td className="py-2 px-3 font-mono text-owner-heading">
                        {r.externalRefundReference || '—'}
                      </td>
                    )}
                    <td className="py-2 px-3">
                      <Badge variant={getRowVariant(r.validationStatus)} size="sm">
                        {r.validationStatus}
                      </Badge>
                    </td>
                    <td className="py-2 px-3 text-right font-semibold">
                      {isRefund
                        ? formatInr(r.refundAmount)
                        : r.grossAmount != null
                        ? `${formatInr(r.grossAmount)} / ${formatInr(r.collectedAmount)}`
                        : '—'}
                    </td>
                    <td className="py-2 px-3 font-mono text-owner-muted">
                      {r.salesEntryId
                        ? `Sale #${r.salesEntryId}`
                        : r.adjustmentId
                        ? `Adjustment #${r.adjustmentId}`
                        : '—'}
                    </td>
                    <td className="py-2 px-3 text-rose-700">{r.errorMessage || '—'}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </div>
      )}
    </Modal>
  );
}
