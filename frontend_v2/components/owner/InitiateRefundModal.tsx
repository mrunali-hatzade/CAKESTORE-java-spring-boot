'use client';

import React, { useState, useEffect, useMemo } from 'react';
import { Banknote, AlertTriangle } from 'lucide-react';
import { Modal } from '@/components/ui/Modal';
import { Button } from '@/components/ui/Button';
import { Input } from '@/components/ui/Input';
import { Textarea } from '@/components/ui/Textarea';
import { Select } from '@/components/ui/Select';
import { Order } from '@/types/order';
import { OfflineRefundMethod, OwnerRefundResponse } from '@/types/refund';
import { ordersApi } from '@/lib/api/orders';
import { refundsApi, getRefundErrorMessage } from '@/lib/api/refunds';
import { useToast } from '@/components/common/Toast';

interface InitiateRefundModalProps {
  isOpen: boolean;
  onClose: () => void;
  initialOrder?: Order | null;
  onCreated: (created: OwnerRefundResponse) => void;
}

export const InitiateRefundModal: React.FC<InitiateRefundModalProps> = ({
  isOpen,
  onClose,
  initialOrder = null,
  onCreated,
}) => {
  const toast = useToast();
  const [eligibleOrders, setEligibleOrders] = useState<Order[]>([]);
  const [loadingOrders, setLoadingOrders] = useState(false);

  const [selectedOrderId, setSelectedOrderId] = useState<string>('');
  const [amount, setAmount] = useState<string>('');
  const [refundMethod, setRefundMethod] = useState<OfflineRefundMethod>('CASH');
  const [reason, setReason] = useState<string>('');
  const [recordDisbursementNow, setRecordDisbursementNow] = useState<boolean>(false);
  const [externalReference, setExternalReference] = useState<string>('');
  const [confirmedOfflineNote, setConfirmedOfflineNote] = useState<boolean>(false);
  const [isSubmitting, setIsSubmitting] = useState<boolean>(false);
  const [attemptKey, setAttemptKey] = useState<string | null>(null);
  const [pendingCreatedRefund, setPendingCreatedRefund] = useState<OwnerRefundResponse | null>(null);

  useEffect(() => {
    if (!isOpen) return;

    const suffix =
      typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function'
        ? crypto.randomUUID()
        : String(Date.now());
    setAttemptKey(`OWNER_REFUND_${suffix}`);
    setPendingCreatedRefund(null);
    setReason('');
    setExternalReference('');
    setRecordDisbursementNow(false);
    setConfirmedOfflineNote(false);
    setRefundMethod('CASH');

    if (initialOrder) {
      setSelectedOrderId(String(initialOrder.id));
      setAmount(String(initialOrder.totalAmount ?? ''));
      setEligibleOrders([initialOrder]);
      return;
    }

    setSelectedOrderId('');
    setAmount('');
    setLoadingOrders(true);
    ordersApi
      .getOwnerOrders(undefined, 'PAID', 0, 50)
      .then((res) => {
        const list = res?.content || [];
        setEligibleOrders(list);
      })
      .catch(() => {
        setEligibleOrders([]);
      })
      .finally(() => setLoadingOrders(false));
  }, [isOpen, initialOrder]);

  const activeOrder = useMemo(() => {
    if (initialOrder) return initialOrder;
    const idNum = Number(selectedOrderId);
    return eligibleOrders.find((o) => o.id === idNum) || null;
  }, [initialOrder, selectedOrderId, eligibleOrders]);

  const handleOrderSelectChange = (val: string) => {
    setSelectedOrderId(val);
    const ord = eligibleOrders.find((o) => String(o.id) === val);
    if (ord) {
      setAmount(String(ord.totalAmount ?? ''));
    }
  };

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (isSubmitting) return;

    if (!activeOrder) {
      toast.error('Please select a paid order to refund.');
      return;
    }

    const numericAmount = Number(amount);
    if (!Number.isFinite(numericAmount) || numericAmount <= 0) {
      toast.error('Please enter a valid refund amount greater than ₹0.');
      return;
    }

    if (activeOrder.totalAmount && numericAmount > Number(activeOrder.totalAmount)) {
      toast.error(`Refund amount cannot exceed order total (₹${Number(activeOrder.totalAmount).toLocaleString('en-IN')}).`);
      return;
    }

    const trimmedReason = reason.trim();
    if (trimmedReason.length < 3) {
      toast.error('Please provide a refund reason (at least 3 characters).');
      return;
    }

    if (recordDisbursementNow && !confirmedOfflineNote) {
      toast.error('Please confirm that you have manually disbursed the offline refund.');
      return;
    }

    setIsSubmitting(true);
    let createdInThisAttempt = pendingCreatedRefund;
    try {
      if (!createdInThisAttempt) {
        const idempotencyKey =
          attemptKey || `OWNER_REFUND_${activeOrder.id}_${Date.now()}`;
        createdInThisAttempt = await refundsApi.initiateRefund({
          orderId: activeOrder.id,
          amount: numericAmount,
          refundMethod,
          reason: trimmedReason,
          idempotencyKey,
          externalReference: externalReference.trim() || undefined,
        });
        setPendingCreatedRefund(createdInThisAttempt);
        onCreated(createdInThisAttempt);
      }

      if (recordDisbursementNow) {
        const settled = await refundsApi.dispatchRefund(
          createdInThisAttempt.id,
          externalReference.trim() || undefined
        );
        onCreated(settled);
        toast.success(`Offline refund ${settled.refundRef} recorded as SETTLED.`);
      } else {
        toast.success(`Refund ${createdInThisAttempt.refundRef} created in APPROVED status.`);
      }
      setPendingCreatedRefund(null);
      setAttemptKey(null);
      onClose();
    } catch (err) {
      if (createdInThisAttempt) {
        toast.error(
          `Refund ${createdInThisAttempt.refundRef} was created (APPROVED), but disbursement failed: ${getRefundErrorMessage(err)}`
        );
      } else {
        toast.error(getRefundErrorMessage(err));
      }
    } finally {
      setIsSubmitting(false);
    }
  };

  return (
    <Modal
      isOpen={isOpen}
      onClose={onClose}
      title="Initiate Owner Refund"
      description="Create a ledger-backed refund request for a paid order."
      maxWidth="lg"
    >
      <form onSubmit={handleSubmit} className="space-y-4">
        {!initialOrder ? (
          <Select
            label="Select Paid Order"
            value={selectedOrderId}
            onChange={(e) => handleOrderSelectChange(e.target.value)}
            disabled={loadingOrders || isSubmitting}
            options={[
              {
                value: '',
                label: loadingOrders
                  ? 'Loading paid orders...'
                  : eligibleOrders.length === 0
                  ? 'No paid orders available'
                  : 'Choose an order...',
              },
              ...eligibleOrders.map((o) => ({
                value: String(o.id),
                label: `#${o.orderNumber} — ${o.customerName || 'Guest'} (₹${Number(o.totalAmount).toLocaleString('en-IN')})`,
              })),
            ]}
          />
        ) : (
          <div className="p-3 rounded-xl bg-owner-canvas border border-owner-border text-xs flex items-center justify-between">
            <div>
              <p className="font-bold text-owner-heading">Order #{initialOrder.orderNumber}</p>
              <p className="text-owner-muted">{initialOrder.customerName || 'Guest Customer'}</p>
            </div>
            <div className="text-right">
              <p className="text-[11px] text-owner-muted">Order Total</p>
              <p className="font-bold text-owner-heading">
                ₹{Number(initialOrder.totalAmount).toLocaleString('en-IN')}
              </p>
            </div>
          </div>
        )}

        <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
          <Input
            label="Refund Amount (₹)"
            type="number"
            step="0.01"
            min="0.01"
            max={activeOrder?.totalAmount ?? undefined}
            value={amount}
            onChange={(e) => setAmount(e.target.value)}
            placeholder="0.00"
            required
            disabled={isSubmitting}
          />

          <Select
            label="Offline Refund Method"
            value={refundMethod}
            onChange={(e) => setRefundMethod(e.target.value as OfflineRefundMethod)}
            disabled={isSubmitting}
            options={[
              { value: 'CASH', label: 'Cash (Offline)' },
              { value: 'MANUAL_UPI', label: 'Manual UPI (Offline)' },
            ]}
          />
        </div>

        <Textarea
          label="Refund Reason"
          placeholder="e.g., Order cancelled by customer before preparation, partial item unavailable..."
          value={reason}
          onChange={(e) => setReason(e.target.value)}
          rows={3}
          required
          disabled={isSubmitting}
        />

        <div className="p-3.5 rounded-xl border border-amber-200 bg-amber-50/60 space-y-2.5">
          <div className="flex items-start gap-2 text-xs text-amber-900">
            <AlertTriangle className="w-4 h-4 text-amber-600 shrink-0 mt-0.5" />
            <p className="text-[11px] leading-relaxed">
              Online Razorpay refunds are disabled. Offline refunds record manual cash or UPI
              disbursements in your ledger (<span className="font-mono">MANUAL_RECORDED</span>);
              CakeStore does not transfer funds electronically.
            </p>
          </div>

          <label className="flex items-center gap-2 text-xs font-semibold text-owner-heading cursor-pointer">
            <input
              type="checkbox"
              checked={recordDisbursementNow}
              onChange={(e) => {
                setRecordDisbursementNow(e.target.checked);
                if (!e.target.checked) setConfirmedOfflineNote(false);
              }}
              disabled={isSubmitting}
              className="rounded border-owner-border text-brand-plum focus:ring-brand-plum"
            />
            <span>Record offline disbursement as settled immediately</span>
          </label>

          {recordDisbursementNow && (
            <div className="space-y-2.5 pt-1">
              <Input
                label="Receipt / UPI Reference (Optional)"
                placeholder="e.g. UTR 412345678901 or Cash Receipt #104"
                value={externalReference}
                onChange={(e) => setExternalReference(e.target.value)}
                disabled={isSubmitting}
              />
              <label className="flex items-start gap-2 text-[11px] text-owner-heading cursor-pointer">
                <input
                  type="checkbox"
                  checked={confirmedOfflineNote}
                  onChange={(e) => setConfirmedOfflineNote(e.target.checked)}
                  disabled={isSubmitting}
                  className="mt-0.5 rounded border-owner-border text-brand-plum focus:ring-brand-plum"
                />
                <span>
                  I confirm I have already returned this amount to the customer outside CakeStore.
                </span>
              </label>
            </div>
          )}
        </div>

        {pendingCreatedRefund && (
          <div className="p-3 rounded-xl border border-blue-200 bg-blue-50 text-xs text-blue-900">
            <p className="font-bold">Refund {pendingCreatedRefund.refundRef} created (APPROVED)</p>
            <p className="text-[11px] text-blue-800 mt-0.5">
              Retrying will complete offline disbursement for this existing request without creating a duplicate refund.
            </p>
          </div>
        )}

        <div className="flex items-center justify-end gap-2 pt-2 border-t border-owner-border">
          <Button type="button" variant="outline" size="sm" onClick={onClose} disabled={isSubmitting}>
            Cancel
          </Button>
          <Button type="submit" variant="primary" size="sm" isLoading={isSubmitting} disabled={isSubmitting}>
            <Banknote className="w-4 h-4 mr-1.5" />
            {pendingCreatedRefund
              ? 'Retry Disbursement'
              : recordDisbursementNow
              ? 'Initiate & Record Settled'
              : 'Create Approved Refund'}
          </Button>
        </div>
      </form>
    </Modal>
  );
};
