'use client';

import React, { useState, useEffect } from 'react';
import {
  CheckCircle2,
  XCircle,
  Ban,
  Banknote,
  AlertTriangle,
  RefreshCw,
  FileText,
  User as UserIcon,
  ShieldCheck,
} from 'lucide-react';
import { Modal } from '@/components/ui/Modal';
import { Button } from '@/components/ui/Button';
import { Input } from '@/components/ui/Input';
import { Textarea } from '@/components/ui/Textarea';
import { ConfirmDialog } from '@/components/ui/ConfirmDialog';
import { RefundStatusBadge } from '@/components/owner/RefundStatusBadge';
import { OwnerRefundResponse } from '@/types/refund';
import { Order } from '@/types/order';
import { ordersApi } from '@/lib/api/orders';
import { refundsApi, getRefundErrorMessage } from '@/lib/api/refunds';
import { useToast } from '@/components/common/Toast';

interface RefundDetailsModalProps {
  refund: OwnerRefundResponse | null;
  isOpen: boolean;
  onClose: () => void;
  onUpdated: (updated: OwnerRefundResponse) => void;
}

export const RefundDetailsModal: React.FC<RefundDetailsModalProps> = ({
  refund,
  isOpen,
  onClose,
  onUpdated,
}) => {
  const toast = useToast();
  const [orderDetails, setOrderDetails] = useState<Order | null>(null);
  const [loadingOrder, setLoadingOrder] = useState(false);

  const [busyAction, setBusyAction] = useState<string | null>(null);
  const [showRejectBox, setShowRejectBox] = useState(false);
  const [rejectionReason, setRejectionReason] = useState('');
  const [externalReference, setExternalReference] = useState('');
  const [confirmState, setConfirmState] = useState<'APPROVE' | 'CANCEL' | 'DISPATCH' | null>(null);

  useEffect(() => {
    if (!isOpen || !refund) {
      setOrderDetails(null);
      setShowRejectBox(false);
      setRejectionReason('');
      setExternalReference('');
      setConfirmState(null);
      return;
    }

    if (refund.orderId) {
      setLoadingOrder(true);
      ordersApi
        .getOrderDetails(refund.orderId)
        .then((ord) => setOrderDetails(ord))
        .catch(() => setOrderDetails(null))
        .finally(() => setLoadingOrder(false));
    }
  }, [isOpen, refund]);

  if (!refund) return null;

  const status = (refund.status || '').toUpperCase();
  const method = (refund.refundMethod || '').toUpperCase();
  const isOfflineMethod = method === 'CASH' || method === 'MANUAL_UPI';
  const isGatewayMethod = method === 'GATEWAY_REFUND';

  const runMutation = async (actionName: string, fn: () => Promise<OwnerRefundResponse>, successMsg: string) => {
    if (busyAction) return;
    setBusyAction(actionName);
    try {
      const updated = await fn();
      onUpdated(updated);
      toast.success(successMsg);
      setShowRejectBox(false);
      setRejectionReason('');
    } catch (err) {
      toast.error(getRefundErrorMessage(err));
    } finally {
      setBusyAction(null);
      setConfirmState(null);
    }
  };

  const handleRejectSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    const trimmed = rejectionReason.trim();
    if (trimmed.length < 3) {
      toast.error('Please enter a clear rejection reason (at least 3 characters).');
      return;
    }
    await runMutation(
      'REJECT',
      () => refundsApi.rejectRefund(refund.id, { rejectionReason: trimmed }),
      `Refund ${refund.refundRef} rejected.`
    );
  };

  return (
    <>
      <Modal
        isOpen={isOpen}
        onClose={onClose}
        title={`Refund ${refund.refundRef}`}
        description={refund.orderNumber ? `Order #${refund.orderNumber}` : undefined}
        maxWidth="2xl"
      >
        <div className="space-y-4">
          {/* Status & Summary Header */}
          <div className="p-4 rounded-2xl bg-owner-canvas border border-owner-border flex flex-wrap items-center justify-between gap-3">
            <div>
              <p className="text-[11px] font-semibold uppercase tracking-wider text-owner-muted">
                Requested Amount
              </p>
              <p className="text-2xl font-bold text-owner-heading font-serif mt-0.5">
                {refund.currency === 'INR' ? '₹' : `${refund.currency} `}
                {Number(refund.requestedAmount).toLocaleString('en-IN', {
                  minimumFractionDigits: 2,
                  maximumFractionDigits: 2,
                })}
              </p>
            </div>
            <div className="flex flex-col items-end gap-1.5">
              <RefundStatusBadge status={status} />
              <span className="text-[11px] font-medium text-owner-muted">
                Method: <strong className="text-owner-heading">{method}</strong>
              </span>
            </div>
          </div>

          {/* Core Metadata Grid */}
          <div className="grid grid-cols-1 sm:grid-cols-2 gap-3 text-xs">
            <div className="p-3 rounded-xl border border-owner-border bg-white space-y-1">
              <p className="text-[11px] font-semibold text-owner-muted">Order & Collection Reference</p>
              <p className="font-bold text-owner-heading">
                {refund.orderNumber ? `#${refund.orderNumber}` : `Order ID #${refund.orderId ?? 'N/A'}`}
              </p>
              <p className="text-owner-muted">
                Original Collection ID: <span className="font-mono text-owner-heading">#{refund.originalCollectionId}</span>
              </p>
              {orderDetails?.financialStatus && (
                <p className="text-owner-muted">
                  Order Financial Status:{' '}
                  <span className="font-semibold text-owner-heading">{orderDetails.financialStatus}</span>
                </p>
              )}
            </div>

            <div className="p-3 rounded-xl border border-owner-border bg-white space-y-1">
              <p className="text-[11px] font-semibold text-owner-muted flex items-center gap-1">
                <UserIcon className="w-3.5 h-3.5" /> Customer & Timestamps
              </p>
              {loadingOrder ? (
                <p className="text-owner-muted">Loading order details...</p>
              ) : orderDetails ? (
                <>
                  <p className="font-bold text-owner-heading">{orderDetails.customerName || 'Guest Customer'}</p>
                  {orderDetails.customerPhone && (
                    <p className="text-owner-muted">{orderDetails.customerPhone}</p>
                  )}
                </>
              ) : (
                <p className="text-owner-muted">Order #{refund.orderNumber || refund.orderId}</p>
              )}
              <p className="text-[11px] text-owner-muted pt-1">
                Requested: {new Date(refund.createdAt).toLocaleString('en-IN')}
              </p>
              <p className="text-[11px] text-owner-muted">
                Updated: {new Date(refund.updatedAt).toLocaleString('en-IN')}
              </p>
            </div>
          </div>

          {/* Reason */}
          <div className="p-3.5 rounded-xl border border-owner-border bg-white space-y-1">
            <p className="text-[11px] font-semibold text-owner-muted flex items-center gap-1">
              <FileText className="w-3.5 h-3.5" /> Refund Reason
            </p>
            <p className="text-xs text-owner-heading leading-relaxed">{refund.reason}</p>
          </div>

          {/* Rejection Reason */}
          {refund.rejectionReason && (
            <div className="p-3.5 rounded-xl border border-slate-300 bg-slate-50 space-y-1">
              <p className="text-[11px] font-bold text-slate-800">Owner Rejection Reason</p>
              <p className="text-xs text-slate-700">{refund.rejectionReason}</p>
            </div>
          )}

          {/* Failure / Processing Diagnostics */}
          {refund.failureMessage && (
            <div className="p-3.5 rounded-xl border border-rose-200 bg-rose-50 space-y-1">
              <p className="text-[11px] font-bold text-rose-900 flex items-center gap-1">
                <AlertTriangle className="w-3.5 h-3.5" /> Processing / Failure Note
              </p>
              <p className="text-xs text-rose-800">{refund.failureMessage}</p>
            </div>
          )}

          {/* Provenance & Financial Distinction Notices */}
          {status === 'SETTLED' && isOfflineMethod && (
            <div className="p-3.5 rounded-xl border border-emerald-200 bg-emerald-50 flex items-start gap-2.5">
              <ShieldCheck className="w-4 h-4 text-emerald-700 shrink-0 mt-0.5" />
              <div className="text-xs text-emerald-900 space-y-0.5">
                <p className="font-bold">
                  Offline Disbursement Recorded (<span className="font-mono">MANUAL_RECORDED</span>)
                </p>
                <p className="text-[11px] text-emerald-800">
                  This ledger entry records the bakery owner&apos;s manual {method} refund disbursement.
                  CakeStore does not transfer funds electronically for offline refunds.
                </p>
              </div>
            </div>
          )}

          {status === 'PARTIALLY_SETTLED' && (
            <div className="p-3.5 rounded-xl border border-purple-200 bg-purple-50 text-xs text-purple-900">
              <p className="font-bold">Partial Settlement Recorded</p>
              <p className="text-[11px] text-purple-800 mt-0.5">
                A partial disbursement has already been settled against this request. Duplicate full
                disbursements are blocked by the ledger.
              </p>
            </div>
          )}

          {status === 'APPROVED' && isGatewayMethod && (
            <div className="p-3.5 rounded-xl border border-amber-200 bg-amber-50 text-xs text-amber-900">
              <p className="font-bold">Online Gateway Refunds Disabled</p>
              <p className="text-[11px] text-amber-800 mt-0.5">
                Razorpay online order checkout and automated gateway refund initiation are currently
                disabled. You may cancel this request or contact support for legacy online orders.
              </p>
            </div>
          )}

          {/* Reject Form (when REQUESTED) */}
          {status === 'REQUESTED' && showRejectBox && (
            <form onSubmit={handleRejectSubmit} className="p-3.5 rounded-xl border border-rose-200 bg-rose-50/40 space-y-3">
              <Textarea
                label="Rejection Reason (Required)"
                placeholder="Explain clearly why this refund request cannot be approved..."
                value={rejectionReason}
                onChange={(e) => setRejectionReason(e.target.value)}
                rows={3}
                required
              />
              <div className="flex items-center justify-end gap-2">
                <Button
                  type="button"
                  variant="outline"
                  size="sm"
                  onClick={() => setShowRejectBox(false)}
                  disabled={busyAction !== null}
                >
                  Cancel
                </Button>
                <Button
                  type="submit"
                  variant="danger"
                  size="sm"
                  isLoading={busyAction === 'REJECT'}
                  disabled={busyAction !== null}
                >
                  Confirm Rejection
                </Button>
              </div>
            </form>
          )}

          {/* Offline Dispatch Input (when APPROVED & CASH / MANUAL_UPI) */}
          {status === 'APPROVED' && isOfflineMethod && (
            <div className="p-4 rounded-xl border border-blue-200 bg-blue-50/50 space-y-3">
              <div className="space-y-1">
                <p className="text-xs font-bold text-blue-950">
                  Record Offline Disbursement ({method})
                </p>
                <p className="text-[11px] text-blue-900 leading-relaxed">
                  Only click below after you have personally returned ₹
                  {Number(refund.requestedAmount).toLocaleString('en-IN')} to the customer via{' '}
                  {method === 'CASH' ? 'cash' : 'manual UPI'}. Recording this marks the refund as{' '}
                  <strong>SETTLED</strong> with <span className="font-mono">MANUAL_RECORDED</span>{' '}
                  provenance; CakeStore does not transfer money.
                </p>
              </div>
              <Input
                label="External Reference / Receipt or UPI UTR (Optional)"
                placeholder={method === 'MANUAL_UPI' ? 'e.g. UTR 412345678901' : 'e.g. Cash receipt #104'}
                value={externalReference}
                onChange={(e) => setExternalReference(e.target.value)}
                disabled={busyAction !== null}
              />
            </div>
          )}

          {/* Action Footer */}
          <div className="flex flex-wrap items-center justify-between gap-2 pt-3 border-t border-owner-border">
            <div className="text-[11px] text-owner-muted font-mono">
              {refund.gatewayRefundId ? `Gateway ID: ${refund.gatewayRefundId}` : `Ref: ${refund.refundRef}`}
            </div>

            <div className="flex flex-wrap items-center gap-2">
              {status === 'REQUESTED' && !showRejectBox && (
                <>
                  <Button
                    type="button"
                    variant="outline"
                    size="sm"
                    onClick={() => setShowRejectBox(true)}
                    disabled={busyAction !== null}
                    className="border-rose-300 text-rose-700 hover:bg-rose-50"
                  >
                    <XCircle className="w-3.5 h-3.5 mr-1.5" />
                    Reject
                  </Button>
                  <Button
                    type="button"
                    variant="primary"
                    size="sm"
                    onClick={() => setConfirmState('APPROVE')}
                    isLoading={busyAction === 'APPROVE'}
                    disabled={busyAction !== null}
                  >
                    <CheckCircle2 className="w-3.5 h-3.5 mr-1.5" />
                    Approve Request
                  </Button>
                </>
              )}

              {status === 'APPROVED' && (
                <>
                  <Button
                    type="button"
                    variant="outline"
                    size="sm"
                    onClick={() => setConfirmState('CANCEL')}
                    isLoading={busyAction === 'CANCEL'}
                    disabled={busyAction !== null}
                  >
                    <Ban className="w-3.5 h-3.5 mr-1.5" />
                    Cancel Request
                  </Button>
                  {isOfflineMethod && (
                    <Button
                      type="button"
                      variant="primary"
                      size="sm"
                      onClick={() => setConfirmState('DISPATCH')}
                      isLoading={busyAction === 'DISPATCH'}
                      disabled={busyAction !== null}
                    >
                      <Banknote className="w-3.5 h-3.5 mr-1.5" />
                      Record Offline Disbursement
                    </Button>
                  )}
                </>
              )}

              {status === 'PROCESSING' && isGatewayMethod && (
                <Button
                  type="button"
                  variant="outline"
                  size="sm"
                  onClick={() =>
                    runMutation(
                      'RECONCILE',
                      () => refundsApi.reconcileRefund(refund.id),
                      'Reconciliation check completed.'
                    )
                  }
                  isLoading={busyAction === 'RECONCILE'}
                  disabled={busyAction !== null}
                >
                  <RefreshCw className="w-3.5 h-3.5 mr-1.5" />
                  Check Gateway Status
                </Button>
              )}

              <Button type="button" variant="ghost" size="sm" onClick={onClose}>
                Close
              </Button>
            </div>
          </div>
        </div>
      </Modal>

      <ConfirmDialog
        isOpen={confirmState === 'APPROVE'}
        onClose={() => setConfirmState(null)}
        onConfirm={() =>
          runMutation(
            'APPROVE',
            () => refundsApi.approveRefund(refund.id),
            `Refund ${refund.refundRef} approved. Proceed to record disbursement when paid.`
          )
        }
        title="Approve Refund Request"
        description={`Approve refund request ${refund.refundRef} for ₹${Number(refund.requestedAmount).toLocaleString('en-IN')}? Approving reserves refundable capacity; the refund is not financially settled until disbursement is recorded.`}
        confirmLabel="Approve Refund"
      />

      <ConfirmDialog
        isOpen={confirmState === 'CANCEL'}
        onClose={() => setConfirmState(null)}
        onConfirm={() =>
          runMutation(
            'CANCEL',
            () => refundsApi.cancelRefund(refund.id),
            `Refund ${refund.refundRef} cancelled.`
          )
        }
        title="Cancel Refund Request"
        description={`Cancel refund request ${refund.refundRef}? This releases the reserved capacity and cannot be undone.`}
        confirmLabel="Cancel Refund Request"
        isDestructive={true}
      />

      <ConfirmDialog
        isOpen={confirmState === 'DISPATCH'}
        onClose={() => setConfirmState(null)}
        onConfirm={() =>
          runMutation(
            'DISPATCH',
            () => refundsApi.dispatchRefund(refund.id, externalReference.trim() || undefined),
            `Offline refund ${refund.refundRef} recorded as SETTLED.`
          )
        }
        title="Confirm Offline Refund Disbursement"
        description={`Confirm that you have manually disbursed ₹${Number(refund.requestedAmount).toLocaleString('en-IN')} via ${method}? CakeStore will record this as SETTLED (MANUAL_RECORDED) for your ledger and does not transfer money.`}
        confirmLabel="Confirm & Record Settled"
      />
    </>
  );
};
