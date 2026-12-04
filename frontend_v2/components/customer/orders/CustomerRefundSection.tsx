'use client';

import React, { useState, useEffect, useCallback, useMemo } from 'react';
import {
  RotateCcw,
  RefreshCw,
  CheckCircle2,
  Clock,
  AlertCircle,
  XCircle,
  Banknote,
  ShieldCheck,
} from 'lucide-react';
import { Card } from '@/components/ui/Card';
import { Button } from '@/components/ui/Button';
import { Input } from '@/components/ui/Input';
import { Textarea } from '@/components/ui/Textarea';
import { ConfirmDialog } from '@/components/ui/ConfirmDialog';
import { RefundStatusBadge } from '@/components/owner/RefundStatusBadge';
import { refundsApi, getRefundErrorMessage } from '@/lib/api/refunds';
import { ApiError } from '@/lib/api/client';
import { CustomerRefundItem, CustomerRefundStatusResponse } from '@/types/refund';
import { useToast } from '@/components/common/Toast';

interface CustomerRefundSectionProps {
  orderNumber: string;
  isCustomerAuthenticated: boolean;
  onRefundUpdated?: () => void;
  onAuthExpired?: () => void;
}

const ACTIVE_STATUSES = new Set(['REQUESTED', 'APPROVED', 'PROCESSING', 'PARTIALLY_SETTLED']);

const CUSTOMER_STATUS_SUMMARY: Record<string, string> = {
  REQUESTED: 'Your refund request has been received and is awaiting review by the bakery.',
  APPROVED: 'The bakery has approved your refund request. Disbursement is pending.',
  PROCESSING: 'Your refund is currently being processed.',
  PARTIALLY_SETTLED: 'A partial refund has been settled. Any remaining eligible balance is shown above.',
  SETTLED: 'Your refund has been completed and recorded as settled.',
  REJECTED: 'The bakery could not approve this refund request.',
  FAILED: 'This refund could not be completed. Please contact the bakery for assistance.',
  CANCELLED: 'This refund request was cancelled.',
};

function formatCurrency(val: number | undefined | null): string {
  const num = Number(val || 0);
  return `₹${num.toLocaleString('en-IN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })}`;
}

function buildTimelineEvents(item: CustomerRefundItem): { label: string; timestamp: string; active: boolean }[] {
  const status = (item.status || '').toUpperCase();
  const events: { label: string; timestamp: string; active: boolean }[] = [
    {
      label: 'Refund requested',
      timestamp: new Date(item.createdAt).toLocaleString('en-IN'),
      active: true,
    },
  ];

  if (status !== 'REQUESTED') {
    const labelMap: Record<string, string> = {
      APPROVED: 'Bakery approved the request',
      PROCESSING: 'Refund processing started',
      PARTIALLY_SETTLED: 'Partial refund settled',
      SETTLED: 'Refund settled',
      REJECTED: 'Bakery declined the request',
      FAILED: 'Refund could not be completed',
      CANCELLED: 'Refund request cancelled',
    };
    events.push({
      label: labelMap[status] || `Status updated: ${status}`,
      timestamp: new Date(item.updatedAt).toLocaleString('en-IN'),
      active: true,
    });
  }

  return events;
}

export const CustomerRefundSection: React.FC<CustomerRefundSectionProps> = ({
  orderNumber,
  isCustomerAuthenticated,
  onRefundUpdated,
  onAuthExpired,
}) => {
  const toast = useToast();

  const [refundStatus, setRefundStatus] = useState<CustomerRefundStatusResponse | null>(null);
  const [isLoading, setIsLoading] = useState(false);
  const [errorMsg, setErrorMsg] = useState<string | null>(null);
  const [isAuthRequired, setIsAuthRequired] = useState(false);

  const [showForm, setShowForm] = useState(false);
  const [amountInput, setAmountInput] = useState('');
  const [reasonInput, setReasonInput] = useState('');
  const [isConfirmOpen, setIsConfirmOpen] = useState(false);
  const [isSubmitting, setIsSubmitting] = useState(false);
  const [attemptKey, setAttemptKey] = useState<string | null>(null);

  const fetchStatus = useCallback(async () => {
    if (!orderNumber) return;
    if (!isCustomerAuthenticated) {
      setIsAuthRequired(true);
      setRefundStatus(null);
      setErrorMsg(null);
      return;
    }

    setIsLoading(true);
    setErrorMsg(null);
    setIsAuthRequired(false);
    try {
      const data = await refundsApi.getCustomerRefundStatus(orderNumber);
      setRefundStatus(data);
      if (data && Number(data.refundableCapacity) > 0) {
        setAmountInput(String(data.refundableCapacity));
      }
    } catch (err) {
      if (err instanceof ApiError && err.status === 401) {
        setIsAuthRequired(true);
        onAuthExpired?.();
      } else {
        setErrorMsg(getRefundErrorMessage(err, 'Unable to load refund status.'));
      }
    } finally {
      setIsLoading(false);
    }
  }, [orderNumber, isCustomerAuthenticated, onAuthExpired]);

  useEffect(() => {
    fetchStatus();
  }, [fetchStatus]);

  const hasActiveRequest = useMemo(() => {
    if (!refundStatus?.refundRequests) return false;
    return refundStatus.refundRequests.some((r) => ACTIVE_STATUSES.has((r.status || '').toUpperCase()));
  }, [refundStatus]);

  const isEligibleToRequest = useMemo(() => {
    if (!refundStatus) return false;
    return (
      Number(refundStatus.settledCollections) > 0 &&
      Number(refundStatus.refundableCapacity) > 0 &&
      !hasActiveRequest
    );
  }, [refundStatus, hasActiveRequest]);

  const ineligibilityExplanation = useMemo(() => {
    if (!refundStatus) return null;
    if (Number(refundStatus.settledCollections) <= 0) {
      return 'No verified payment has been collected for this order yet, so a refund request is not available.';
    }
    if (hasActiveRequest) {
      return 'An active refund request is already in progress for this order.';
    }
    if (Number(refundStatus.refundableCapacity) <= 0) {
      return 'The full collected amount for this order has already been refunded.';
    }
    return null;
  }, [refundStatus, hasActiveRequest]);

  const handleOpenConfirm = (e: React.FormEvent) => {
    e.preventDefault();
    if (!refundStatus || isSubmitting) return;

    const numericAmount = Number(amountInput);
    const maxCap = Number(refundStatus.refundableCapacity);
    if (!Number.isFinite(numericAmount) || numericAmount < 0.01) {
      toast.error('Please enter a refund amount greater than ₹0.');
      return;
    }
    if (numericAmount > maxCap) {
      toast.error(`Requested amount cannot exceed the remaining refundable amount (${formatCurrency(maxCap)}).`);
      return;
    }
    if (reasonInput.trim().length < 3) {
      toast.error('Please enter a clear reason for your refund request (at least 3 characters).');
      return;
    }

    if (!attemptKey) {
      const suffix =
        typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function'
          ? crypto.randomUUID()
          : String(Date.now());
      setAttemptKey(`CUST_REFUND_${orderNumber}_${suffix}`);
    }
    setIsConfirmOpen(true);
  };

  const handleConfirmSubmit = async () => {
    if (!refundStatus || isSubmitting) return;
    setIsSubmitting(true);
    try {
      const updated = await refundsApi.submitCustomerRefundRequest(orderNumber, {
        amount: Number(amountInput),
        reason: reasonInput.trim(),
        idempotencyKey: attemptKey || undefined,
      });
      setRefundStatus(updated);
      setShowForm(false);
      setReasonInput('');
      setAttemptKey(null);
      toast.success('Refund request submitted. The bakery will review it shortly.');
      onRefundUpdated?.();
    } catch (err) {
      if (err instanceof ApiError && err.status === 401) {
        setIsAuthRequired(true);
        onAuthExpired?.();
      }
      toast.error(getRefundErrorMessage(err, 'Unable to submit refund request.'));
    } finally {
      setIsSubmitting(false);
      setIsConfirmOpen(false);
    }
  };

  return (
    <Card className="mt-6 p-5 sm:p-6 bg-white border border-brand-border/80 rounded-3xl shadow-soft space-y-5">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex items-center gap-2.5">
          <div className="w-9 h-9 rounded-xl bg-brand-blush text-brand-plum flex items-center justify-center">
            <RotateCcw className="w-4 h-4" />
          </div>
          <div>
            <h2 className="text-base sm:text-lg font-serif font-bold text-brand-espresso">
              Refunds &amp; Eligibility
            </h2>
            <p className="text-[11px] text-brand-muted">
              Track refund status or submit a request for collected payments.
            </p>
          </div>
        </div>

        {isCustomerAuthenticated && (
          <Button
            type="button"
            variant="outline"
            size="sm"
            onClick={fetchStatus}
            disabled={isLoading}
          >
            <RefreshCw className={`w-3.5 h-3.5 mr-1.5 ${isLoading ? 'animate-spin' : ''}`} />
            Refresh
          </Button>
        )}
      </div>

      {isAuthRequired ? (
        <div className="p-4 rounded-2xl bg-brand-cream-light/70 border border-brand-border text-xs text-brand-espresso flex items-start gap-2.5">
          <ShieldCheck className="w-4 h-4 text-brand-plum shrink-0 mt-0.5" />
          <p className="leading-relaxed">
            Verify your mobile number via OTP on this order page to view refund eligibility and submit or track refund requests.
          </p>
        </div>
      ) : isLoading ? (
        <div className="space-y-3 animate-pulse" aria-label="Loading refund status">
          <div className="grid grid-cols-1 sm:grid-cols-3 gap-3">
            <div className="h-16 rounded-2xl bg-brand-cream-light" />
            <div className="h-16 rounded-2xl bg-brand-cream-light" />
            <div className="h-16 rounded-2xl bg-brand-cream-light" />
          </div>
          <div className="h-20 rounded-2xl bg-brand-cream-light" />
        </div>
      ) : errorMsg ? (
        <div className="p-4 rounded-2xl bg-rose-50 border border-rose-200 flex flex-col sm:flex-row sm:items-center justify-between gap-3">
          <div className="flex items-start gap-2 text-xs text-rose-800">
            <AlertCircle className="w-4 h-4 text-rose-600 shrink-0 mt-0.5" />
            <span>{errorMsg}</span>
          </div>
          <Button type="button" variant="outline" size="sm" onClick={fetchStatus}>
            Retry
          </Button>
        </div>
      ) : refundStatus ? (
        <>
          {/* Financial Summary Grid */}
          <div className="grid grid-cols-1 sm:grid-cols-3 gap-3 text-xs">
            <div className="p-3.5 rounded-2xl bg-brand-cream-light/60 border border-brand-border/70">
              <span className="text-[11px] text-brand-muted block">Collected Amount</span>
              <span className="text-base font-bold text-brand-espresso font-serif">
                {formatCurrency(refundStatus.settledCollections)}
              </span>
            </div>

            <div className="p-3.5 rounded-2xl bg-brand-cream-light/60 border border-brand-border/70">
              <span className="text-[11px] text-brand-muted block">Settled Refunds</span>
              <span className="text-base font-bold text-emerald-700 font-serif">
                {formatCurrency(refundStatus.settledRefunds)}
              </span>
            </div>

            <div className="p-3.5 rounded-2xl bg-brand-cream-light/60 border border-brand-border/70">
              <span className="text-[11px] text-brand-muted block">Remaining Refundable</span>
              <span className="text-base font-bold text-brand-plum font-serif">
                {formatCurrency(refundStatus.refundableCapacity)}
              </span>
            </div>
          </div>

          {/* Eligibility / Request CTA */}
          {isEligibleToRequest ? (
            !showForm ? (
              <div className="p-4 rounded-2xl bg-emerald-50/60 border border-emerald-200 flex flex-col sm:flex-row sm:items-center justify-between gap-3">
                <div className="text-xs text-emerald-950">
                  <p className="font-bold">Eligible for Refund Request</p>
                  <p className="text-[11px] text-emerald-800 mt-0.5">
                    You can request up to {formatCurrency(refundStatus.refundableCapacity)} for review by the bakery.
                  </p>
                </div>
                <Button
                  type="button"
                  variant="primary"
                  size="sm"
                  onClick={() => {
                    const suffix =
                      typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function'
                        ? crypto.randomUUID()
                        : String(Date.now());
                    setAttemptKey(`CUST_REFUND_${orderNumber}_${suffix}`);
                    setAmountInput(String(refundStatus.refundableCapacity));
                    setShowForm(true);
                  }}
                >
                  <RotateCcw className="w-3.5 h-3.5 mr-1.5" />
                  Request Refund
                </Button>
              </div>
            ) : (
              <form
                onSubmit={handleOpenConfirm}
                className="p-4 sm:p-5 rounded-2xl bg-brand-cream-light/50 border border-brand-border space-y-4"
              >
                <div className="flex items-center justify-between">
                  <h3 className="text-sm font-bold text-brand-espresso">Submit Refund Request</h3>
                  <span className="text-[11px] font-semibold text-brand-plum">
                    Max eligible: {formatCurrency(refundStatus.refundableCapacity)}
                  </span>
                </div>

                <Input
                  label="Refund Amount (₹)"
                  type="number"
                  step="0.01"
                  min="0.01"
                  max={refundStatus.refundableCapacity}
                  value={amountInput}
                  onChange={(e) => setAmountInput(e.target.value)}
                  required
                  disabled={isSubmitting}
                />

                <Textarea
                  label="Reason for Refund"
                  placeholder="Describe why you are requesting a refund..."
                  value={reasonInput}
                  onChange={(e) => setReasonInput(e.target.value)}
                  rows={3}
                  required
                  disabled={isSubmitting}
                />

                <div className="flex items-center justify-end gap-2">
                  <Button
                    type="button"
                    variant="outline"
                    size="sm"
                    onClick={() => {
                      setShowForm(false);
                      setAttemptKey(null);
                    }}
                    disabled={isSubmitting}
                  >
                    Cancel
                  </Button>
                  <Button type="submit" variant="primary" size="sm" isLoading={isSubmitting}>
                    Review &amp; Submit
                  </Button>
                </div>
              </form>
            )
          ) : (
            ineligibilityExplanation && (
              <div className="p-3.5 rounded-2xl bg-brand-cream-light/60 border border-brand-border text-xs text-brand-muted">
                {ineligibilityExplanation}
              </div>
            )
          )}

          {/* Refund Requests History & Timeline */}
          {refundStatus.refundRequests && refundStatus.refundRequests.length > 0 ? (
            <div className="space-y-3">
              <h3 className="text-xs font-bold uppercase tracking-wider text-brand-muted">
                Refund Requests ({refundStatus.refundRequests.length})
              </h3>
              {refundStatus.refundRequests.map((item) => {
                const status = (item.status || '').toUpperCase();
                const events = buildTimelineEvents(item);
                return (
                  <div
                    key={item.refundRef}
                    className="p-4 rounded-2xl border border-brand-border bg-brand-cream-light/30 space-y-3"
                  >
                    <div className="flex flex-wrap items-start justify-between gap-2">
                      <div>
                        <p className="font-mono text-xs font-bold text-brand-espresso">
                          {item.refundRef}
                        </p>
                        <p className="text-[11px] text-brand-muted mt-0.5">
                          Requested: {formatCurrency(item.requestedAmount)} · Method: {item.refundMethod}
                        </p>
                      </div>
                      <RefundStatusBadge status={status} />
                    </div>

                    <p className="text-xs text-brand-espresso">
                      {CUSTOMER_STATUS_SUMMARY[status] || `Current status: ${status}`}
                    </p>

                    <div className="text-xs bg-white p-3 rounded-xl border border-brand-border/60">
                      <span className="text-[11px] font-semibold text-brand-muted block">Your Reason</span>
                      <span className="text-brand-espresso">{item.reason}</span>
                    </div>

                    {status === 'REJECTED' && item.rejectionReason && (
                      <div className="p-3 rounded-xl bg-rose-50 border border-rose-200 text-xs text-rose-900 flex items-start gap-2">
                        <XCircle className="w-4 h-4 text-rose-600 shrink-0 mt-0.5" />
                        <div>
                          <span className="font-bold block">Bakery Rejection Explanation</span>
                          <span>{item.rejectionReason}</span>
                        </div>
                      </div>
                    )}

                    {/* Timeline from backend timestamps */}
                    <div className="pt-1 space-y-1.5">
                      {events.map((ev, idx) => (
                        <div key={idx} className="flex items-center justify-between text-[11px] text-brand-muted">
                          <span className="flex items-center gap-1.5 text-brand-espresso font-medium">
                            {status === 'SETTLED' && idx === events.length - 1 ? (
                              <Banknote className="w-3.5 h-3.5 text-emerald-600" />
                            ) : status === 'REJECTED' && idx === events.length - 1 ? (
                              <XCircle className="w-3.5 h-3.5 text-rose-600" />
                            ) : idx === 0 ? (
                              <Clock className="w-3.5 h-3.5 text-brand-plum" />
                            ) : (
                              <CheckCircle2 className="w-3.5 h-3.5 text-brand-plum" />
                            )}
                            <span>{ev.label}</span>
                          </span>
                          <span>{ev.timestamp}</span>
                        </div>
                      ))}
                    </div>
                  </div>
                );
              })}
            </div>
          ) : (
            <div className="p-4 rounded-2xl border border-dashed border-brand-border text-center text-xs text-brand-muted">
              No refund requests have been submitted for this order yet.
            </div>
          )}
        </>
      ) : null}

      <ConfirmDialog
        isOpen={isConfirmOpen}
        onClose={() => setIsConfirmOpen(false)}
        onConfirm={handleConfirmSubmit}
        title="Confirm Refund Request"
        description={`Submit a refund request of ${formatCurrency(Number(amountInput))} for Order #${orderNumber}? The bakery owner will review your request before any refund is disbursed.`}
        confirmLabel="Submit Request"
      />
    </Card>
  );
};
