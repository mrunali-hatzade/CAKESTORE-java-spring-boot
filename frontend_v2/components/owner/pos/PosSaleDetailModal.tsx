'use client';

import React, { useState } from 'react';
import { Modal } from '@/components/ui/Modal';
import { Badge } from '@/components/ui/Badge';
import { Button } from '@/components/ui/Button';
import { ConfirmDialog } from '@/components/ui/ConfirmDialog';
import { LoadingState } from '@/components/ui/LoadingState';
import { ErrorState } from '@/components/ui/ErrorState';
import { useToast } from '@/components/common/Toast';
import { posApi, getPosErrorMessage } from '@/lib/api/pos';
import { PosPaymentMethod, PosSaleDetailDTO } from '@/types/pos';

interface PosSaleDetailModalProps {
  isOpen: boolean;
  onClose: () => void;
  detail: PosSaleDetailDTO | null;
  isLoading: boolean;
  error: string | null;
  onRetry?: () => void;
  onUpdated: (updated: PosSaleDetailDTO) => void;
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
    case 'RECORDED':
    case 'COMPLETED':
      return 'success';
    case 'PARTIALLY_REFUNDED':
      return 'warning';
    case 'VOIDED':
    case 'CANCELLED':
    case 'REFUNDED':
      return 'error';
    default:
      return 'default';
  }
}

export function PosSaleDetailModal({
  isOpen,
  onClose,
  detail,
  isLoading,
  error,
  onRetry,
  onUpdated,
}: PosSaleDetailModalProps) {
  const toast = useToast();
  const sale = detail?.sale;

  // Collection form
  const [colMethod, setColMethod] = useState<PosPaymentMethod>('CASH');
  const [colAmount, setColAmount] = useState('');
  const [colRef, setColRef] = useState('');
  const [submitting, setSubmitting] = useState(false);

  // Void form
  const [voidReason, setVoidReason] = useState('');
  const [voidConfirmOpen, setVoidConfirmOpen] = useState(false);

  // Refund form
  const [refundAmount, setRefundAmount] = useState('');
  const [refundReason, setRefundReason] = useState('');

  // Correction form
  const [corrDelta, setCorrDelta] = useState('');
  const [corrReason, setCorrReason] = useState('');

  const remainingToCollect = sale ? Math.max(0, sale.netRevenue - sale.collectedAmount) : 0;
  const maxRefundable = sale ? Math.max(0, sale.collectedAmount - sale.refundAmount) : 0;
  const isVoided = sale?.status === 'VOIDED' || sale?.status === 'CANCELLED';

  const handleRecordCollection = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!sale || submitting) return;
    const amt = Number(colAmount);
    if (!Number.isFinite(amt) || amt <= 0) {
      toast.error('Enter a valid collection amount greater than zero.');
      return;
    }
    setSubmitting(true);
    try {
      const updated = await posApi.recordCollection(sale.id, {
        paymentMethod: colMethod,
        amount: amt,
        paymentReference: colRef.trim() || undefined,
        idempotencyKey: `POS-COL-${sale.id}-${Date.now()}`,
      });
      toast.success('Collection recorded.');
      setColAmount('');
      setColRef('');
      onUpdated(updated);
    } catch (err) {
      toast.error(getPosErrorMessage(err, 'Failed to record collection.'));
    } finally {
      setSubmitting(false);
    }
  };

  const handleVoidSale = async () => {
    if (!sale || submitting) return;
    if (!voidReason.trim()) {
      toast.error('A void reason is required.');
      return;
    }
    setSubmitting(true);
    setVoidConfirmOpen(false);
    try {
      const updated = await posApi.cancelSale(sale.id, {
        reason: voidReason.trim(),
        idempotencyKey: `POS-VOID-${sale.id}-${Date.now()}`,
      });
      toast.success('Sale voided.');
      setVoidReason('');
      onUpdated(updated);
    } catch (err) {
      toast.error(getPosErrorMessage(err, 'Failed to void sale.'));
    } finally {
      setSubmitting(false);
    }
  };

  const handleRefundSale = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!sale || submitting) return;
    const amt = Number(refundAmount);
    if (!Number.isFinite(amt) || amt <= 0 || !refundReason.trim()) {
      toast.error('Enter a valid refund amount and mandatory reason.');
      return;
    }
    setSubmitting(true);
    try {
      const updated = await posApi.refundSale(sale.id, {
        amount: amt,
        reason: refundReason.trim(),
        idempotencyKey: `POS-REF-${sale.id}-${Date.now()}`,
      });
      toast.success('Manual refund recorded.');
      setRefundAmount('');
      setRefundReason('');
      onUpdated(updated);
    } catch (err) {
      toast.error(getPosErrorMessage(err, 'Failed to record refund.'));
    } finally {
      setSubmitting(false);
    }
  };

  const handleCorrectSale = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!sale || submitting) return;
    const delta = Number(corrDelta);
    if (!Number.isFinite(delta) || delta === 0 || !corrReason.trim()) {
      toast.error('Enter a non-zero correction amount and mandatory reason.');
      return;
    }
    setSubmitting(true);
    try {
      const updated = await posApi.correctSale(sale.id, {
        amountDelta: delta,
        reason: corrReason.trim(),
        idempotencyKey: `POS-CORR-${sale.id}-${Date.now()}`,
      });
      toast.success('Correction recorded.');
      setCorrDelta('');
      setCorrReason('');
      onUpdated(updated);
    } catch (err) {
      toast.error(getPosErrorMessage(err, 'Failed to record correction.'));
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <>
      <Modal
        isOpen={isOpen}
        onClose={onClose}
        title={sale ? `POS Sale #${sale.id}` : 'POS Sale Details'}
      >
        {isLoading ? (
          <LoadingState message="Loading sale details..." />
        ) : error ? (
          <ErrorState message={error} onRetry={onRetry} />
        ) : !detail || !sale ? (
          <p className="text-sm text-text-secondary py-6 text-center">No sale details available.</p>
        ) : (
          <div className="space-y-5 text-sm max-h-[75vh] overflow-y-auto pr-1">
            {/* Summary */}
            <div className="grid grid-cols-2 sm:grid-cols-4 gap-3 p-3.5 rounded-xl bg-surface-subtle border border-surface-border">
              <div>
                <p className="text-xs text-text-secondary">Mode / Channel</p>
                <p className="font-medium text-text-primary mt-0.5">
                  {sale.entryMode || 'POS'} · {sale.sourceChannel}
                </p>
              </div>
              <div>
                <p className="text-xs text-text-secondary">Date</p>
                <p className="font-medium text-text-primary mt-0.5">{formatDate(sale.saleDate)}</p>
              </div>
              <div>
                <p className="text-xs text-text-secondary">Customer</p>
                <p className="font-medium text-text-primary mt-0.5">
                  {sale.customerName || 'Walk-in'}
                  {sale.customerPhone ? ` (${sale.customerPhone})` : ''}
                </p>
              </div>
              <div>
                <p className="text-xs text-text-secondary">Status</p>
                <div className="mt-1">
                  <Badge variant={getStatusVariant(sale.status)}>{sale.status}</Badge>
                </div>
              </div>
            </div>

            {/* Financial Summary */}
            <div className="grid grid-cols-2 sm:grid-cols-5 gap-2.5">
              <div className="p-2.5 rounded-lg border border-surface-border bg-white">
                <p className="text-xs text-text-secondary">Gross</p>
                <p className="font-semibold">{formatInr(sale.grossAmount)}</p>
              </div>
              <div className="p-2.5 rounded-lg border border-surface-border bg-white">
                <p className="text-xs text-text-secondary">Discount</p>
                <p className="font-semibold">{formatInr(sale.discountAmount)}</p>
              </div>
              <div className="p-2.5 rounded-lg border border-surface-border bg-white">
                <p className="text-xs text-text-secondary">Refunded</p>
                <p className="font-semibold text-rose-700">{formatInr(sale.refundAmount)}</p>
              </div>
              <div className="p-2.5 rounded-lg border border-brand-plum/30 bg-brand-plum/5">
                <p className="text-xs text-brand-plum font-medium">Net Revenue</p>
                <p className="font-bold text-brand-plum">{formatInr(sale.netRevenue)}</p>
              </div>
              <div className="p-2.5 rounded-lg border border-surface-border bg-white">
                <p className="text-xs text-text-secondary">Collected</p>
                <p className="font-semibold text-emerald-700">{formatInr(sale.collectedAmount)}</p>
              </div>
            </div>

            {/* Historical Item Snapshots */}
            {detail.items.length > 0 && (
              <div>
                <h4 className="text-xs font-semibold uppercase tracking-wider text-text-secondary mb-2">
                  Item Snapshots ({detail.items.length})
                </h4>
                <div className="divide-y divide-surface-border border border-surface-border rounded-lg bg-white">
                  {detail.items.map((item) => (
                    <div key={item.id} className="p-2.5 flex items-center justify-between gap-2">
                      <div>
                        <p className="font-medium text-text-primary">
                          {item.productNameSnapshot}
                          {item.variantNameSnapshot ? ` (${item.variantNameSnapshot})` : ''} × {item.quantity}
                        </p>
                        <p className="text-xs text-text-secondary">
                          Unit: {formatInr(item.unitPrice)} · Discount: {formatInr(item.discountAmount)}
                        </p>
                      </div>
                      <span className="font-semibold">{formatInr(item.lineTotal)}</span>
                    </div>
                  ))}
                </div>
              </div>
            )}

            {/* Collection History */}
            <div>
              <h4 className="text-xs font-semibold uppercase tracking-wider text-text-secondary mb-2">
                Collection History ({detail.collections.length})
              </h4>
              {detail.collections.length === 0 ? (
                <p className="text-xs text-text-secondary">No collections recorded yet.</p>
              ) : (
                <div className="divide-y divide-surface-border border border-surface-border rounded-lg bg-white">
                  {detail.collections.map((c) => (
                    <div key={c.id} className="p-2.5 flex items-center justify-between gap-2">
                      <div>
                        <p className="font-medium text-text-primary">
                          {c.paymentMethod}
                          {c.paymentReference ? ` · ${c.paymentReference}` : ''}
                        </p>
                        <p className="text-xs text-text-secondary">{formatDate(c.collectedAt)}</p>
                      </div>
                      <span className="font-semibold text-emerald-700">{formatInr(c.amount)}</span>
                    </div>
                  ))}
                </div>
              )}
            </div>

            {/* Adjustment / Refund History */}
            {detail.adjustments.length > 0 && (
              <div>
                <h4 className="text-xs font-semibold uppercase tracking-wider text-text-secondary mb-2">
                  Refund &amp; Adjustment History ({detail.adjustments.length})
                </h4>
                <div className="divide-y divide-surface-border border border-surface-border rounded-lg bg-white">
                  {detail.adjustments.map((a) => (
                    <div key={a.id} className="p-2.5 flex items-center justify-between gap-2">
                      <div>
                        <p className="font-medium text-text-primary">{a.adjustmentType}</p>
                        <p className="text-xs text-text-secondary">
                          {a.reason || 'No reason'} · {formatDate(a.createdAt)}
                        </p>
                      </div>
                      <span className="font-semibold text-rose-700">{formatInr(a.amount)}</span>
                    </div>
                  ))}
                </div>
              </div>
            )}

            {/* Record Additional Collection */}
            {!isVoided && remainingToCollect > 0 && (
              <form onSubmit={handleRecordCollection} className="p-3 rounded-lg border border-surface-border bg-surface-subtle space-y-2">
                <p className="text-xs font-semibold text-text-primary">
                  Record Collection (Remaining: {formatInr(remainingToCollect)})
                </p>
                <div className="grid grid-cols-1 sm:grid-cols-3 gap-2">
                  <select
                    aria-label="Additional collection method"
                    value={colMethod}
                    onChange={(e) => setColMethod(e.target.value as PosPaymentMethod)}
                    className="px-2.5 py-1.5 text-xs border border-surface-border rounded bg-white"
                  >
                    <option value="CASH">CASH</option>
                    <option value="UPI">UPI (Owner-confirmed)</option>
                    <option value="CARD">CARD</option>
                    <option value="OTHER">OTHER</option>
                  </select>
                  <input
                    type="number"
                    step="0.01"
                    min="0.01"
                    aria-label="Additional collection amount"
                    placeholder="Amount"
                    value={colAmount}
                    onChange={(e) => setColAmount(e.target.value)}
                    className="px-2.5 py-1.5 text-xs border border-surface-border rounded bg-white"
                  />
                  <input
                    type="text"
                    aria-label="Additional collection reference"
                    placeholder="Reference (optional)"
                    value={colRef}
                    onChange={(e) => setColRef(e.target.value)}
                    className="px-2.5 py-1.5 text-xs border border-surface-border rounded bg-white"
                  />
                </div>
                <Button type="submit" size="sm" variant="primary" disabled={submitting}>
                  Add Collection
                </Button>
              </form>
            )}

            {/* Refund Form */}
            {maxRefundable > 0 && (
              <form onSubmit={handleRefundSale} className="p-3 rounded-lg border border-surface-border bg-surface-subtle space-y-2">
                <p className="text-xs font-semibold text-text-primary">
                  Record Manual Refund (Max eligible: {formatInr(maxRefundable)})
                </p>
                <div className="grid grid-cols-1 sm:grid-cols-2 gap-2">
                  <input
                    type="number"
                    step="0.01"
                    min="0.01"
                    aria-label="Refund amount"
                    placeholder="Refund amount"
                    value={refundAmount}
                    onChange={(e) => setRefundAmount(e.target.value)}
                    className="px-2.5 py-1.5 text-xs border border-surface-border rounded bg-white"
                  />
                  <input
                    type="text"
                    aria-label="Refund reason"
                    placeholder="Mandatory refund reason"
                    value={refundReason}
                    onChange={(e) => setRefundReason(e.target.value)}
                    className="px-2.5 py-1.5 text-xs border border-surface-border rounded bg-white"
                  />
                </div>
                <Button type="submit" size="sm" variant="secondary" disabled={submitting}>
                  Record Refund
                </Button>
              </form>
            )}

            {/* Correction & Void */}
            {!isVoided && (
              <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
                <form onSubmit={handleCorrectSale} className="p-3 rounded-lg border border-surface-border bg-surface-subtle space-y-2">
                  <p className="text-xs font-semibold text-text-primary">Correction (+/-)</p>
                  <input
                    type="number"
                    step="0.01"
                    aria-label="Correction delta"
                    placeholder="Delta (e.g. 100 or -50)"
                    value={corrDelta}
                    onChange={(e) => setCorrDelta(e.target.value)}
                    className="w-full px-2.5 py-1.5 text-xs border border-surface-border rounded bg-white"
                  />
                  <input
                    type="text"
                    aria-label="Correction reason"
                    placeholder="Mandatory reason"
                    value={corrReason}
                    onChange={(e) => setCorrReason(e.target.value)}
                    className="w-full px-2.5 py-1.5 text-xs border border-surface-border rounded bg-white"
                  />
                  <Button type="submit" size="sm" variant="secondary" disabled={submitting}>
                    Apply Correction
                  </Button>
                </form>

                <div className="p-3 rounded-lg border border-rose-200 bg-rose-50/40 space-y-2">
                  <p className="text-xs font-semibold text-rose-800">Void / Cancel Sale</p>
                  {sale.collectedAmount > 0 && (
                    <p className="text-xs text-amber-800">
                      Note: {formatInr(sale.collectedAmount)} collected will remain auditable as a refund obligation.
                    </p>
                  )}
                  <input
                    type="text"
                    aria-label="Void reason"
                    placeholder="Mandatory void reason"
                    value={voidReason}
                    onChange={(e) => setVoidReason(e.target.value)}
                    className="w-full px-2.5 py-1.5 text-xs border border-rose-200 rounded bg-white"
                  />
                  <Button
                    type="button"
                    size="sm"
                    variant="secondary"
                    disabled={submitting || !voidReason.trim()}
                    onClick={() => setVoidConfirmOpen(true)}
                  >
                    Void Sale
                  </Button>
                </div>
              </div>
            )}
          </div>
        )}
      </Modal>

      <ConfirmDialog
        isOpen={voidConfirmOpen}
        onClose={() => setVoidConfirmOpen(false)}
        onConfirm={handleVoidSale}
        title="Confirm Void Sale"
        description={
          sale && sale.collectedAmount > 0
            ? `This sale has ${formatInr(sale.collectedAmount)} collected. Voiding will set net revenue to ₹0.00 and retain the refund obligation. Continue?`
            : 'Voiding this sale will set net revenue to ₹0.00. Continue?'
        }
      />
    </>
  );
}
