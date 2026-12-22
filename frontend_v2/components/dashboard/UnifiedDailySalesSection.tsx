'use client';

import React, { useCallback, useEffect, useRef, useState } from 'react';
import {
  AlertTriangle,
  Banknote,
  Calendar,
  CreditCard,
  Info,
  Package,
  RefreshCw,
  Store,
  TrendingUp,
} from 'lucide-react';
import { dailyDashboardApi } from '@/lib/api/dailyDashboard';
import { DailyDashboardResponse } from '@/types/dailyDashboard';
import { useOwner } from '@/context/OwnerContext';
import { Card } from '@/components/ui/Card';
import { Button } from '@/components/ui/Button';
import { Badge } from '@/components/ui/Badge';

const formatInr = (value: number | null | undefined): string =>
  `₹${Number(value ?? 0).toLocaleString('en-IN', {
    minimumFractionDigits: 2,
    maximumFractionDigits: 2,
  })}`;

const getTodayInTimezone = (timeZone?: string | null): string => {
  const tz = timeZone && timeZone.trim() ? timeZone.trim() : 'Asia/Kolkata';
  try {
    return new Intl.DateTimeFormat('en-CA', { timeZone: tz }).format(new Date());
  } catch {
    return new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Kolkata' }).format(new Date());
  }
};

export function UnifiedDailySalesSection() {
  const { shop } = useOwner();
  const initialDate = getTodayInTimezone(shop?.timezone);
  const [fromDate, setFromDate] = useState<string>(initialDate);
  const [toDate, setToDate] = useState<string>(initialDate);
  const hasManualSelectionRef = useRef<boolean>(false);
  const fetchSeqRef = useRef<number>(0);
  const [rangeError, setRangeError] = useState<string | null>(null);
  const [data, setData] = useState<DailyDashboardResponse | null>(null);
  const [isLoading, setIsLoading] = useState<boolean>(true);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    if (shop?.timezone && !hasManualSelectionRef.current) {
      const tzToday = getTodayInTimezone(shop.timezone);
      setFromDate(tzToday);
      setToDate(tzToday);
    }
  }, [shop?.timezone]);

  useEffect(() => {
    return () => {
      fetchSeqRef.current += 1;
    };
  }, []);

  const loadDashboard = useCallback(async (from: string, to: string) => {
    if (from > to) {
      setRangeError('From date cannot be after To date.');
      return;
    }
    const diffDays =
      Math.floor((new Date(to).getTime() - new Date(from).getTime()) / (1000 * 60 * 60 * 24)) + 1;
    if (diffDays > 366) {
      setRangeError('Date range cannot exceed 366 days.');
      return;
    }
    const seq = ++fetchSeqRef.current;
    setRangeError(null);
    setIsLoading(true);
    setError(null);
    try {
      const res = await dailyDashboardApi.getDailyDashboard({ fromDate: from, toDate: to });
      if (seq !== fetchSeqRef.current) return;
      setData(res);
    } catch (err: unknown) {
      if (seq !== fetchSeqRef.current) return;
      const message = err instanceof Error ? err.message : 'Failed to load daily sales dashboard.';
      setError(message);
    } finally {
      if (seq === fetchSeqRef.current) {
        setIsLoading(false);
      }
    }
  }, []);

  useEffect(() => {
    loadDashboard(fromDate, toDate);
  }, [fromDate, toDate, loadDashboard]);

  return (
    <section aria-label="Unified Daily Sales Dashboard" className="space-y-4">
      <div className="flex flex-col sm:flex-row sm:items-center sm:justify-between gap-3 bg-white p-4 rounded-xl border border-owner-border shadow-soft">
        <div>
          <h2 className="text-lg font-bold font-serif text-owner-heading">
            Unified Daily Sales &amp; Settlement
          </h2>
          <p className="text-xs text-owner-muted">
            Combines online orders, COD, and Manual POS{data?.timezone ? ` (${data.timezone})` : ''}.
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-2">
          <label className="text-xs text-owner-muted flex items-center gap-1.5">
            <Calendar className="w-3.5 h-3.5" />
            <span>From</span>
            <input
              type="date"
              aria-label="From date"
              value={fromDate}
              onChange={(e) => {
                hasManualSelectionRef.current = true;
                setFromDate(e.target.value);
              }}
              className="border border-owner-border rounded-lg px-2 py-1 text-xs text-owner-heading bg-white"
            />
          </label>
          <label className="text-xs text-owner-muted flex items-center gap-1.5">
            <span>To</span>
            <input
              type="date"
              aria-label="To date"
              value={toDate}
              onChange={(e) => {
                hasManualSelectionRef.current = true;
                setToDate(e.target.value);
              }}
              className="border border-owner-border rounded-lg px-2 py-1 text-xs text-owner-heading bg-white"
            />
          </label>
          <Button
            variant="outline"
            size="sm"
            onClick={() => loadDashboard(fromDate, toDate)}
            disabled={isLoading}
          >
            <RefreshCw className={`w-3.5 h-3.5 mr-1 ${isLoading ? 'animate-spin' : ''}`} />
            Refresh
          </Button>
        </div>
      </div>

      {rangeError && (
        <div role="alert" className="p-3 rounded-lg bg-amber-50 border border-amber-200 text-xs text-amber-800">
          {rangeError}
        </div>
      )}

      {isLoading && (
        <Card className="p-6 border-owner-border bg-white text-center text-sm text-owner-muted">
          Loading unified daily sales...
        </Card>
      )}

      {!isLoading && error && (
        <Card className="p-6 border-rose-200 bg-rose-50/60 flex flex-col sm:flex-row sm:items-center sm:justify-between gap-3">
          <div className="text-sm text-rose-800">{error}</div>
          <Button variant="outline" size="sm" onClick={() => loadDashboard(fromDate, toDate)}>
            Retry
          </Button>
        </Card>
      )}

      {!isLoading && !error && data && (
        <>
          {data.activeTransactionCount === 0 && (
            <Card className="p-5 border-owner-border bg-white text-center text-sm text-owner-muted">
              No active sales recorded for {data.fromDate} to {data.toDate}.
            </Card>
          )}

          {/* A. Daily Sales Overview */}
          <div className="grid grid-cols-2 lg:grid-cols-4 gap-3">
            <Card className="p-4 border-owner-border bg-white shadow-soft">
              <div className="flex items-center justify-between text-xs text-owner-muted">
                <span>Product Gross Sales</span>
                <TrendingUp className="w-4 h-4 text-brand-plum" />
              </div>
              <p className="text-xl font-bold font-serif text-owner-heading mt-1.5">
                {formatInr(data.productGrossSales)}
              </p>
              <span className="text-[11px] text-owner-muted">
                {data.onlineOrderCount} online · {data.posTransactionCount} POS
              </span>
            </Card>

            <Card className="p-4 border-owner-border bg-white shadow-soft">
              <div className="flex items-center justify-between text-xs text-owner-muted">
                <span>Net Product Revenue</span>
                <Banknote className="w-4 h-4 text-emerald-700" />
              </div>
              <p className="text-xl font-bold font-serif text-owner-heading mt-1.5">
                {formatInr(data.netRevenue)}
              </p>
              <span className="text-[11px] text-owner-muted">
                Discounts: {formatInr(data.productDiscounts)} · Refunds: {formatInr(data.totalCustomerRefunds)}
              </span>
            </Card>

            <Card className="p-4 border-owner-border bg-white shadow-soft">
              <div className="flex items-center justify-between text-xs text-owner-muted">
                <span>Delivery &amp; Tax</span>
                <Package className="w-4 h-4 text-amber-700" />
              </div>
              <p className="text-xl font-bold font-serif text-owner-heading mt-1.5">
                {formatInr(data.deliveryIncome)}
              </p>
              <span className="text-[11px] text-owner-muted">
                Known tax: {formatInr(data.knownTaxTotal)} ({data.unknownTaxCount} unknown)
              </span>
            </Card>

            <Card className="p-4 border-owner-border bg-white shadow-soft">
              <div className="flex items-center justify-between text-xs text-owner-muted">
                <span>Total Collected</span>
                <CreditCard className="w-4 h-4 text-blue-700" />
              </div>
              <p className="text-xl font-bold font-serif text-owner-heading mt-1.5">
                {formatInr(data.totalCollected)}
              </p>
              <span className="text-[11px] text-owner-muted">
                Net of correction reversals
              </span>
            </Card>
          </div>

          {/* D. Refund, Discrepancy & Legacy Fee Notices */}
          {(!data.refundComponentAttributionSupported ||
            data.overRefundDiscrepancyAmount > 0 ||
            (data.unresolvedLegacyFeeEntryCount ?? 0) > 0) && (
            <div className="space-y-2">
              {(!data.refundComponentAttributionSupported || data.overRefundDiscrepancyAmount > 0) && (
                <div className="p-3 rounded-xl bg-amber-50/80 border border-amber-200 text-xs text-amber-900 flex items-start gap-2">
                  <AlertTriangle className="w-4 h-4 text-amber-700 shrink-0 mt-0.5" />
                  <div className="space-y-1">
                    {!data.refundComponentAttributionSupported && (
                      <p>
                        Product, delivery, and tax refund attribution is unavailable. Total customer refunds ({formatInr(data.totalCustomerRefunds)}) are reported separately.
                      </p>
                    )}
                    {data.overRefundDiscrepancyAmount > 0 && (
                      <p className="font-semibold text-rose-800">
                        Over-refund discrepancy detected: {formatInr(data.overRefundDiscrepancyAmount)}
                      </p>
                    )}
                  </div>
                </div>
              )}

              {(data.unresolvedLegacyFeeEntryCount ?? 0) > 0 && (
                <div
                  role="alert"
                  className="p-3 rounded-xl bg-amber-50/80 border border-amber-200 text-xs text-amber-900 flex items-start gap-2"
                >
                  <AlertTriangle className="w-4 h-4 text-amber-700 shrink-0 mt-0.5" />
                  <p>
                    {data.unresolvedLegacyFeeEntryCount} historical sales{' '}
                    {data.unresolvedLegacyFeeEntryCount === 1 ? 'entry has' : 'entries have'} unresolved fee attribution. Their fees have not been reliably classified, so these amounts should not be treated as confirmed net receivables. Settlement allocation for affected entries remains restricted until fee attribution is resolved.
                  </p>
                </div>
              )}
            </div>
          )}

          {/* B. Collections & C. Settlement Overview */}
          <div className="grid grid-cols-1 lg:grid-cols-2 gap-4">
            <Card className="p-4 border-owner-border bg-white shadow-soft space-y-4">
              <div className="space-y-2">
                <h3 className="text-sm font-semibold text-owner-heading">Collection by Source</h3>
                <div className="space-y-1.5 text-xs">
                  <div className="flex items-center justify-between gap-2">
                    <span className="text-owner-muted font-medium">Bakery-Direct Collected</span>
                    <span className="font-medium text-owner-heading">
                      {formatInr(data.bakeryDirectCollected ?? 0)}
                    </span>
                  </div>
                  <div className="pl-3 border-l-2 border-owner-border flex items-center justify-between gap-2 text-[11px] text-owner-muted">
                    <span>Includes Card-Acquirer (subset)</span>
                    <span>{formatInr(data.cardAcquirerCollected ?? 0)}</span>
                  </div>
                  <div className="flex items-center justify-between gap-2">
                    <span className="text-owner-muted font-medium">Aggregator Collected</span>
                    <span className="font-medium text-owner-heading">
                      {formatInr(data.aggregatorCollected ?? 0)}
                    </span>
                  </div>
                  {(data.unknownLegacyCollected ?? 0) > 0 && (
                    <div className="flex items-center justify-between gap-2">
                      <span className="text-owner-muted font-medium">Unknown Legacy Collected</span>
                      <span className="font-medium text-owner-heading">
                        {formatInr(data.unknownLegacyCollected)}
                      </span>
                    </div>
                  )}
                  <div className="pt-1.5 border-t border-owner-border flex items-center justify-between gap-2 font-semibold text-owner-heading">
                    <span>Total Collected</span>
                    <span>{formatInr(data.totalCollected ?? 0)}</span>
                  </div>
                </div>
              </div>

              <div className="pt-3 border-t border-owner-border space-y-2">
                <h3 className="text-sm font-semibold text-owner-heading">Collections by Method</h3>
                {data.collectionsByMethod.length === 0 ? (
                  <p className="text-xs text-owner-muted">No collections recorded in this period.</p>
                ) : (
                  <div className="space-y-2">
                    {data.collectionsByMethod.map((c) => (
                      <div key={c.paymentMethod} className="flex items-center justify-between text-xs">
                        <span className="text-owner-muted">{c.paymentMethod}</span>
                        <span className="font-medium text-owner-heading">{formatInr(c.netCollected)}</span>
                      </div>
                    ))}
                  </div>
                )}
              </div>
            </Card>

            <Card className="p-4 border-owner-border bg-white shadow-soft space-y-4">
              <div className="flex items-center justify-between">
                <h3 className="text-sm font-semibold text-owner-heading">Settlement Overview</h3>
                <Badge variant="info" className="text-[10px] flex items-center gap-1">
                  <Info className="w-3 h-3" /> Distinct Date Bases
                </Badge>
              </div>
              <div className="space-y-2 text-xs">
                <div className="flex items-center justify-between gap-2">
                  <span className="text-owner-muted" title="Settlement obligations from sales made during the selected period">
                    Expected Settlement (Sales-Date Basis)
                  </span>
                  <span className="font-medium text-owner-heading">{formatInr(data.expectedSettlement)}</span>
                </div>
                <div className="flex items-center justify-between gap-2">
                  <span className="text-owner-muted" title="Payouts received during the selected period">
                    Actual Settlement (Payout-Date Basis)
                  </span>
                  <span className="font-medium text-owner-heading">{formatInr(data.actualSettlement)}</span>
                </div>
                <div className="flex items-center justify-between gap-2">
                  <span className="text-owner-muted" title="Current unpaid balance for sales made during the selected period">
                    Outstanding Settlement
                  </span>
                  <span className="font-medium text-owner-heading">{formatInr(data.outstandingSettlement)}</span>
                </div>
                {data.overSettledAmount > 0 && (
                  <div className="flex items-center justify-between gap-2 text-amber-800">
                    <span title="Allocations linked to sales in this period that exceed expected obligations">
                      Over-Settled Amount
                    </span>
                    <span className="font-semibold">{formatInr(data.overSettledAmount)}</span>
                  </div>
                )}
                {data.pendingReconciliationGatewayAmount > 0 && (
                  <div className="flex items-center justify-between gap-2 text-blue-800">
                    <span>Pending Reconciliation Gateway</span>
                    <span className="font-semibold">{formatInr(data.pendingReconciliationGatewayAmount)}</span>
                  </div>
                )}
                <p className="text-[11px] text-owner-muted pt-1">
                  Expected = sales obligations in this period · Actual = payouts received in this period · Outstanding / Over-settled = current status of sales made in this period.
                </p>
              </div>

              <div className="pt-3 border-t border-owner-border grid grid-cols-1 sm:grid-cols-2 gap-4 text-xs">
                <div className="space-y-1.5">
                  <h4 className="font-semibold text-owner-heading">Aggregator Settlement</h4>
                  <div className="flex items-center justify-between gap-2">
                    <span className="text-owner-muted">Expected</span>
                    <span className="font-medium text-owner-heading">
                      {formatInr(data.expectedAggregatorSettlement ?? 0)}
                    </span>
                  </div>
                  <div className="flex items-center justify-between gap-2">
                    <span className="text-owner-muted">Actual</span>
                    <span className="font-medium text-owner-heading">
                      {formatInr(data.actualAggregatorSettlement ?? 0)}
                    </span>
                  </div>
                  <div className="flex items-center justify-between gap-2">
                    <span className="text-owner-muted">Outstanding</span>
                    <span className="font-medium text-owner-heading">
                      {formatInr(data.outstandingAggregatorSettlement ?? 0)}
                    </span>
                  </div>
                  {(data.overSettledAggregatorAmount ?? 0) > 0 && (
                    <div className="flex items-center justify-between gap-2 text-amber-800">
                      <span>Over-settled</span>
                      <span className="font-semibold">
                        {formatInr(data.overSettledAggregatorAmount)}
                      </span>
                    </div>
                  )}
                </div>

                <div className="space-y-1.5">
                  <h4 className="font-semibold text-owner-heading">Card-Acquirer Settlement</h4>
                  <div className="flex items-center justify-between gap-2">
                    <span className="text-owner-muted">Expected</span>
                    <span className="font-medium text-owner-heading">
                      {formatInr(data.expectedCardAcquirerSettlement ?? 0)}
                    </span>
                  </div>
                  <div className="flex items-center justify-between gap-2">
                    <span className="text-owner-muted">Actual</span>
                    <span className="font-medium text-owner-heading">
                      {formatInr(data.actualCardAcquirerSettlement ?? 0)}
                    </span>
                  </div>
                  <div className="flex items-center justify-between gap-2">
                    <span className="text-owner-muted">Outstanding</span>
                    <span className="font-medium text-owner-heading">
                      {formatInr(data.outstandingCardAcquirerSettlement ?? 0)}
                    </span>
                  </div>
                  {(data.overSettledCardAcquirerAmount ?? 0) > 0 && (
                    <div className="flex items-center justify-between gap-2 text-amber-800">
                      <span>Over-settled</span>
                      <span className="font-semibold">
                        {formatInr(data.overSettledCardAcquirerAmount)}
                      </span>
                    </div>
                  )}
                </div>
              </div>
            </Card>
          </div>

          {/* E. Sales Channels & F. Product Performance */}
          <div className="grid grid-cols-1 lg:grid-cols-2 gap-4">
            <Card className="p-4 border-owner-border bg-white shadow-soft space-y-3">
              <div className="flex items-center gap-1.5">
                <Store className="w-4 h-4 text-brand-plum" />
                <h3 className="text-sm font-semibold text-owner-heading">Sales by Channel</h3>
              </div>
              {data.salesByChannel.length === 0 ? (
                <p className="text-xs text-owner-muted">No channel activity in this period.</p>
              ) : (
                <div className="space-y-2 text-xs">
                  {data.salesByChannel.map((ch) => (
                    <div key={ch.channel} className="flex items-center justify-between">
                      <span className="text-owner-muted">
                        {ch.channel} ({ch.transactionCount})
                      </span>
                      <span className="font-medium text-owner-heading">{formatInr(ch.netRevenue)}</span>
                    </div>
                  ))}
                </div>
              )}
            </Card>

            <Card className="p-4 border-owner-border bg-white shadow-soft space-y-3">
              <h3 className="text-sm font-semibold text-owner-heading">Product Performance</h3>
              {data.salesByProduct.length === 0 && data.unitemizedQuickTotalCount === 0 ? (
                <p className="text-xs text-owner-muted">No product sales in this period.</p>
              ) : (
                <div className="space-y-2 text-xs">
                  {data.salesByProduct.slice(0, 5).map((p) => (
                    <div key={p.productKey} className="flex items-center justify-between">
                      <span className="text-owner-muted">
                        {p.productName} × {p.quantitySold}
                      </span>
                      <span className="font-medium text-owner-heading">{formatInr(p.grossSales)}</span>
                    </div>
                  ))}
                  {data.unitemizedQuickTotalCount > 0 && (
                    <div className="pt-2 border-t border-owner-border flex items-center justify-between text-amber-900">
                      <span>Unitemized Quick-Total POS ({data.unitemizedQuickTotalCount})</span>
                      <span className="font-semibold">{formatInr(data.unitemizedQuickTotalGross)}</span>
                    </div>
                  )}
                </div>
              )}
            </Card>
          </div>
        </>
      )}
    </section>
  );
}
