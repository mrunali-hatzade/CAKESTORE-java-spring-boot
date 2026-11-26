'use client';

import React from 'react';
import { ShoppingBag, Truck, CheckCircle2, AlertCircle, Banknote, IndianRupee, ShieldAlert } from 'lucide-react';
import { Card } from '@/components/ui/Card';
import { DailyOperationsSummary } from '@/types/operations';

interface DailyKpiGridProps {
  summary: DailyOperationsSummary | null;
  isLoading: boolean;
}

export const DailyKpiGrid: React.FC<DailyKpiGridProps> = ({ summary, isLoading }) => {
  if (isLoading || !summary) {
    return (
      <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-5 gap-4">
        {[1, 2, 3, 4, 5].map((idx) => (
          <Card key={idx} className="p-4 animate-pulse">
            <div className="h-4 bg-owner-canvas rounded w-24 mb-3" />
            <div className="h-8 bg-owner-canvas rounded w-16 mb-2" />
            <div className="h-3 bg-owner-canvas rounded w-32" />
          </Card>
        ))}
      </div>
    );
  }

  const bookedGrossFormatted = Number(summary.bookedOrdersGrossValue || 0).toLocaleString('en-IN', {
    minimumFractionDigits: 2,
    maximumFractionDigits: 2,
  });

  const fulfilledValueFormatted = Number(summary.fulfilledOrdersValue || 0).toLocaleString('en-IN', {
    minimumFractionDigits: 2,
    maximumFractionDigits: 2,
  });

  return (
    <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-5 gap-4">
      {/* 1. Orders Booked on Date */}
      <Card className="p-4 border-owner-border bg-white shadow-soft">
        <div className="flex items-center justify-between">
          <span className="text-xs font-medium text-owner-muted">Orders Booked</span>
          <div className="w-8 h-8 rounded-lg bg-blue-50 text-blue-700 flex items-center justify-center">
            <ShoppingBag className="w-4 h-4" />
          </div>
        </div>
        <p className="text-2xl font-bold font-serif text-owner-heading mt-2">
          {summary.bookedOrdersCount}
        </p>
        <span className="text-[11px] text-blue-600 font-medium inline-flex items-center mt-1">
          Gross Value: ₹{bookedGrossFormatted}
        </span>
      </Card>

      {/* 2. Today's Fulfillment Schedule */}
      <Card className="p-4 border-owner-border bg-white shadow-soft">
        <div className="flex items-center justify-between">
          <span className="text-xs font-medium text-owner-muted">Scheduled Fulfillment</span>
          <div className="w-8 h-8 rounded-lg bg-purple-50 text-purple-700 flex items-center justify-center">
            <Truck className="w-4 h-4" />
          </div>
        </div>
        <p className="text-2xl font-bold font-serif text-owner-heading mt-2">
          {summary.scheduledFulfillmentCount}
        </p>
        <span className="text-[11px] text-purple-700 font-medium inline-flex items-center mt-1">
          {summary.scheduledDeliveriesCount} Deliveries &bull; {summary.scheduledPickupsCount} Pickups
        </span>
      </Card>

      {/* 3. Fulfilled Order Value */}
      <Card className="p-4 border-owner-border bg-white shadow-soft">
        <div className="flex items-center justify-between">
          <span className="text-xs font-medium text-owner-muted">Fulfilled Value</span>
          <div className="w-8 h-8 rounded-lg bg-emerald-50 text-emerald-700 flex items-center justify-center">
            <CheckCircle2 className="w-4 h-4" />
          </div>
        </div>
        <p className="text-2xl font-bold font-serif text-owner-heading mt-2">
          ₹{fulfilledValueFormatted}
        </p>
        <span className="text-[11px] text-emerald-700 font-medium inline-flex items-center mt-1">
          {summary.completedFulfillmentCount} of {summary.scheduledFulfillmentCount} orders completed
        </span>
      </Card>

      {/* 4. Payments Collected (Verified vs Pending Ledger) */}
      <Card className="p-4 border-owner-border bg-white shadow-soft">
        <div className="flex items-center justify-between">
          <span className="text-xs font-medium text-owner-muted">Payments Collected</span>
          <div className="w-8 h-8 rounded-lg bg-amber-50 text-amber-700 flex items-center justify-center">
            <Banknote className="w-4 h-4" />
          </div>
        </div>
        {summary.paymentsCollectedSupported && summary.paymentsCollected !== null ? (
          <>
            <p className="text-2xl font-bold font-serif text-owner-heading mt-2">
              ₹{Number(summary.paymentsCollected).toLocaleString('en-IN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })}
            </p>
            <span className="text-[11px] text-emerald-600 font-medium inline-flex items-center mt-1">
              Verified collections
            </span>
          </>
        ) : (
          <>
            <div className="mt-2 flex items-center gap-1.5 text-amber-800">
              <span className="text-lg font-bold font-serif">—</span>
              <span className="text-[11px] font-semibold bg-amber-100/90 px-1.5 py-0.5 rounded border border-amber-300">
                Phase 2.10.8B
              </span>
            </div>
            <span className="text-[10px] text-owner-muted font-medium inline-block mt-1 leading-tight" title={summary.paymentCollectionNote}>
              Ledger integration pending
            </span>
          </>
        )}
      </Card>

      {/* 5. Outstanding Customer Balance */}
      <Card className="p-4 border-owner-border bg-white shadow-soft">
        <div className="flex items-center justify-between">
          <span className="text-xs font-medium text-owner-muted">Outstanding Balance</span>
          <div className="w-8 h-8 rounded-lg bg-rose-50 text-rose-700 flex items-center justify-center">
            <IndianRupee className="w-4 h-4" />
          </div>
        </div>
        {summary.outstandingBalanceSupported && summary.outstandingBalance !== null ? (
          <>
            <p className="text-2xl font-bold font-serif text-owner-heading mt-2">
              ₹{Number(summary.outstandingBalance).toLocaleString('en-IN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })}
            </p>
            <span className="text-[11px] text-rose-600 font-medium inline-flex items-center mt-1">
              {summary.unpaidOrdersCount} unpaid orders
            </span>
          </>
        ) : (
          <>
            <div className="mt-2 flex items-center gap-1.5 text-rose-900">
              <span className="text-lg font-bold font-serif">{summary.unpaidOrdersCount}</span>
              <span className="text-[11px] font-semibold text-owner-muted">
                unpaid orders
              </span>
            </div>
            <span className="text-[10px] text-owner-muted font-medium inline-block mt-1 leading-tight" title={summary.balanceCalculationNote}>
              Advance ledger pending
            </span>
          </>
        )}
      </Card>
    </div>
  );
};
