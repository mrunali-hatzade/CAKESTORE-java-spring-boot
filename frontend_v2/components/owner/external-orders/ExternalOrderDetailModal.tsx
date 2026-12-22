'use client';

import React, { useState } from 'react';
import { Modal } from '@/components/ui/Modal';
import { Badge } from '@/components/ui/Badge';
import { Button } from '@/components/ui/Button';
import { LoadingState } from '@/components/ui/LoadingState';
import { ErrorState } from '@/components/ui/ErrorState';
import { externalOrdersApi, getExternalOrderErrorMessage } from '@/lib/api/externalOrders';
import { ExternalOrderResponse, ExternalPrepStatus } from '@/types/externalOrders';
import { useToast } from '@/components/common/Toast';

interface ExternalOrderDetailModalProps {
  isOpen: boolean;
  onClose: () => void;
  order: ExternalOrderResponse | null;
  loading: boolean;
  error: string | null;
  onRetry?: () => void;
  onUpdated: (updated: ExternalOrderResponse) => void;
}

const ALLOWED_PREP_TRANSITIONS: Record<ExternalPrepStatus, ExternalPrepStatus[]> = {
  NEW: ['ACCEPTED', 'CANCELLED'],
  ACCEPTED: ['PREPARING', 'CANCELLED'],
  PREPARING: ['READY', 'CANCELLED'],
  READY: ['COMPLETED', 'CANCELLED'],
  COMPLETED: [],
  CANCELLED: [],
};

function formatInr(amount: number | null | undefined): string {
  const num = typeof amount === 'number' && !Number.isNaN(amount) ? amount : 0;
  return new Intl.NumberFormat('en-IN', {
    style: 'currency',
    currency: 'INR',
    minimumFractionDigits: 2,
    maximumFractionDigits: 2,
  }).format(num);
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

export function getPrepStatusVariant(status?: string): 'success' | 'warning' | 'error' | 'default' {
  switch (status) {
    case 'COMPLETED':
    case 'READY':
      return 'success';
    case 'ACCEPTED':
    case 'PREPARING':
      return 'warning';
    case 'CANCELLED':
      return 'error';
    default:
      return 'default';
  }
}

export function ExternalOrderDetailModal({
  isOpen,
  onClose,
  order,
  loading,
  error,
  onRetry,
  onUpdated,
}: ExternalOrderDetailModalProps) {
  const toast = useToast();
  const [reason, setReason] = useState('');
  const [updatingStatus, setUpdatingStatus] = useState<ExternalPrepStatus | null>(null);
  const [actionError, setActionError] = useState<string | null>(null);

  const currentPrepStatus = order?.fulfillment?.prepStatus;
  const allowedNext = currentPrepStatus ? ALLOWED_PREP_TRANSITIONS[currentPrepStatus] || [] : [];

  const handleTransition = async (target: ExternalPrepStatus) => {
    if (!order || updatingStatus) return;
    setUpdatingStatus(target);
    setActionError(null);
    try {
      const updated = await externalOrdersApi.updatePreparationStatus(order.salesEntryId, {
        prepStatus: target,
        reason: reason.trim() || undefined,
      });
      setReason('');
      toast.success(`Preparation status updated to ${target}.`);
      onUpdated(updated);
    } catch (err) {
      const msg = getExternalOrderErrorMessage(err, 'Failed to update preparation status.');
      setActionError(msg);
      toast.error(msg);
    } finally {
      setUpdatingStatus(null);
    }
  };

  return (
    <Modal
      isOpen={isOpen}
      onClose={onClose}
      title={order ? `External Order #${order.salesEntryId}` : 'External Order Details'}
      description={
        order?.externalReference
          ? `Ref: ${order.externalReference} • Channel: ${order.sourceChannel}`
          : order
          ? `Channel: ${order.sourceChannel}`
          : undefined
      }
      maxWidth="2xl"
    >
      {loading ? (
        <div className="py-8">
          <LoadingState message="Loading external order details..." />
        </div>
      ) : error ? (
        <ErrorState title="Could not load order" message={error} onRetry={onRetry} />
      ) : !order ? null : (
        <div className="space-y-5 text-xs">
          {/* Header summary */}
          <div className="flex flex-wrap items-center justify-between gap-3 p-3.5 rounded-xl bg-owner-canvas border border-owner-border">
            <div className="space-y-1">
              <div className="flex flex-wrap items-center gap-2">
                <Badge variant="default" size="sm">{order.sourceChannel}</Badge>
                <Badge variant={getPrepStatusVariant(currentPrepStatus)} size="sm">
                  {currentPrepStatus || 'UNKNOWN'}
                </Badge>
                <span className="text-[11px] font-mono text-owner-muted">
                  Mode: {order.orderEntryMode || order.entryMode}
                </span>
              </div>
              <p className="text-[11px] text-owner-muted">
                Sale Date: <strong className="text-owner-heading">{formatDateTime(order.saleDate)}</strong>
              </p>
            </div>
            <div className="text-right">
              <p className="text-[11px] text-owner-muted">Financial Status</p>
              <p className="font-semibold text-owner-heading">{order.status}</p>
            </div>
          </div>

          {/* Customer & Fulfillment Info */}
          <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
            <div className="p-3 rounded-xl border border-owner-border bg-white space-y-1">
              <p className="text-[11px] font-semibold uppercase tracking-wider text-owner-muted">Customer</p>
              <p className="font-semibold text-owner-heading">{order.customerName || 'Walk-in / Not provided'}</p>
              <p className="text-owner-muted">{order.customerPhone || 'No phone recorded'}</p>
            </div>
            <div className="p-3 rounded-xl border border-owner-border bg-white space-y-1">
              <p className="text-[11px] font-semibold uppercase tracking-wider text-owner-muted">Fulfillment</p>
              <p className="font-semibold text-owner-heading">
                Type: {order.fulfillment?.fulfillmentType || 'Standard'}
              </p>
              {order.fulfillment?.notes && (
                <p className="text-owner-muted">Notes: {order.fulfillment.notes}</p>
              )}
            </div>
          </div>

          {/* Items or Summary */}
          <div className="space-y-2">
            <p className="text-[11px] font-semibold uppercase tracking-wider text-owner-muted">
              {order.items && order.items.length > 0 ? 'Order Items' : 'Summary Entry'}
            </p>
            {order.items && order.items.length > 0 ? (
              <div className="overflow-x-auto border border-owner-border rounded-xl">
                <table className="w-full text-left text-xs">
                  <thead className="bg-owner-canvas text-owner-muted border-b border-owner-border">
                    <tr>
                      <th className="py-2 px-3">Item</th>
                      <th className="py-2 px-3 text-right">Qty</th>
                      <th className="py-2 px-3 text-right">Unit Price</th>
                      <th className="py-2 px-3 text-right">Discount</th>
                      <th className="py-2 px-3 text-right">Line Total</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-owner-border">
                    {order.items.map((item) => (
                      <tr key={item.id}>
                        <td className="py-2 px-3">
                          <span className="font-medium text-owner-heading">{item.productNameSnapshot}</span>
                          {item.variantNameSnapshot && (
                            <span className="text-owner-muted ml-1">({item.variantNameSnapshot})</span>
                          )}
                        </td>
                        <td className="py-2 px-3 text-right">{item.quantity}</td>
                        <td className="py-2 px-3 text-right">{formatInr(item.unitPrice)}</td>
                        <td className="py-2 px-3 text-right">{formatInr(item.discountAmount)}</td>
                        <td className="py-2 px-3 text-right font-semibold">{formatInr(item.lineTotal)}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            ) : (
              <div className="p-3 rounded-xl border border-owner-border bg-owner-canvas/40 text-owner-muted">
                Summary / Quick Total order — Gross: <strong className="text-owner-heading">{formatInr(order.grossAmount)}</strong>
              </div>
            )}
          </div>

          {/* Payment & Collection Source Breakdown */}
          <div className="space-y-2">
            <p className="text-[11px] font-semibold uppercase tracking-wider text-owner-muted">
              Collections (Payment Method & Collection Source)
            </p>
            {order.collections && order.collections.length > 0 ? (
              <div className="overflow-x-auto border border-owner-border rounded-xl">
                <table className="w-full text-left text-xs">
                  <thead className="bg-owner-canvas text-owner-muted border-b border-owner-border">
                    <tr>
                      <th className="py-2 px-3">Collection Source</th>
                      <th className="py-2 px-3">Payment Method</th>
                      <th className="py-2 px-3">Reference</th>
                      <th className="py-2 px-3 text-right">Amount</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-owner-border">
                    {order.collections.map((c) => (
                      <tr key={c.id}>
                        <td className="py-2 px-3 font-medium text-owner-heading">{c.collectionSource}</td>
                        <td className="py-2 px-3">{c.paymentMethod}</td>
                        <td className="py-2 px-3 font-mono text-owner-muted">{c.paymentReference || '—'}</td>
                        <td className="py-2 px-3 text-right font-semibold">{formatInr(c.amount)}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            ) : (
              <div className="p-3 rounded-xl border border-owner-border bg-owner-canvas/40 text-owner-muted">
                No payments collected yet (Unpaid balance: <strong className="text-owner-heading">{formatInr(order.customerPayable)}</strong>).
              </div>
            )}
          </div>

          {/* Server-Authoritative Financials */}
          <div className="p-3.5 rounded-xl border border-owner-border bg-white space-y-2">
            <p className="text-[11px] font-semibold uppercase tracking-wider text-owner-muted">
              Server-Computed Financial Summary
            </p>
            <div className="grid grid-cols-2 sm:grid-cols-4 gap-3">
              <div>
                <p className="text-owner-muted">Gross</p>
                <p className="font-semibold text-owner-heading">{formatInr(order.grossAmount)}</p>
              </div>
              <div>
                <p className="text-owner-muted">Discount</p>
                <p className="font-semibold text-owner-heading">{formatInr(order.discountAmount)}</p>
              </div>
              <div>
                <p className="text-owner-muted">Delivery & Tax</p>
                <p className="font-semibold text-owner-heading">
                  {formatInr((order.deliveryCharge || 0) + (order.taxAmount || 0))}
                </p>
              </div>
              <div>
                <p className="text-owner-muted">Customer Payable</p>
                <p className="font-bold text-brand-espresso">{formatInr(order.customerPayable)}</p>
              </div>
              <div>
                <p className="text-owner-muted">Collected</p>
                <p className="font-semibold text-emerald-700">{formatInr(order.collectedAmount)}</p>
              </div>
              <div>
                <p className="text-owner-muted">Platform / Gateway Fees</p>
                <p className="font-semibold text-owner-heading">
                  {formatInr((order.platformFeeAmount || 0) + (order.gatewayFeeAmount || 0))}
                </p>
              </div>
              <div>
                <p className="text-owner-muted">Net Revenue</p>
                <p className="font-bold text-owner-heading">{formatInr(order.netRevenue)}</p>
              </div>
              <div>
                <p className="text-owner-muted">Expected Settlement</p>
                <p className="font-semibold text-owner-heading">{formatInr(order.expectedSettlementAmount)}</p>
              </div>
            </div>
          </div>

          {/* Preparation Status Update Controls */}
          {allowedNext.length > 0 ? (
            <div className="p-3.5 rounded-xl border border-owner-border bg-owner-canvas/40 space-y-3">
              <p className="text-[11px] font-semibold uppercase tracking-wider text-owner-muted">
                Update Preparation Status
              </p>
              {actionError && (
                <div className="p-2.5 rounded-lg bg-rose-50 border border-rose-200 text-rose-800 text-xs">
                  {actionError}
                </div>
              )}
              <input
                type="text"
                placeholder="Optional reason or kitchen note (max 500 chars)"
                value={reason}
                maxLength={500}
                onChange={(e) => setReason(e.target.value)}
                disabled={Boolean(updatingStatus)}
                className="w-full px-3 py-2 rounded-lg border border-owner-border bg-white text-xs text-owner-heading focus:outline-none focus:ring-2 focus:ring-brand-plum/30"
              />
              <div className="flex flex-wrap gap-2">
                {allowedNext.map((target) => (
                  <Button
                    key={target}
                    size="sm"
                    variant={target === 'CANCELLED' ? 'outline' : 'primary'}
                    isLoading={updatingStatus === target}
                    disabled={Boolean(updatingStatus)}
                    onClick={() => handleTransition(target)}
                    className={target === 'CANCELLED' ? 'border-rose-200 text-rose-700 hover:bg-rose-50' : ''}
                  >
                    Mark as {target}
                  </Button>
                ))}
              </div>
            </div>
          ) : (
            <div className="p-3 rounded-xl border border-owner-border bg-owner-canvas/40 text-owner-muted">
              Preparation status <strong>{currentPrepStatus}</strong> is terminal.
            </div>
          )}
        </div>
      )}
    </Modal>
  );
}
