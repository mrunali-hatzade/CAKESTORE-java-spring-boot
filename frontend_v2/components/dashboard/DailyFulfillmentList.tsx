'use client';

import React from 'react';
import Link from 'next/link';
import { Truck, Store, Clock, Phone, MapPin, CheckCircle2, ChevronDown, ShoppingBag } from 'lucide-react';
import { Card } from '@/components/ui/Card';
import { Button } from '@/components/ui/Button';
import { Badge } from '@/components/ui/Badge';
import { DailyFulfillmentItem } from '@/types/operations';

interface DailyFulfillmentListProps {
  items: DailyFulfillmentItem[];
  isLoading: boolean;
  typeFilter: 'ALL' | 'DELIVERY' | 'PICKUP';
  setTypeFilter: (t: 'ALL' | 'DELIVERY' | 'PICKUP') => void;
  statusFilter: 'ALL' | 'PENDING' | 'COMPLETED';
  setStatusFilter: (s: 'ALL' | 'PENDING' | 'COMPLETED') => void;
  onUpdatePaymentStatus: (orderId: number, status: 'PAID' | 'PENDING') => Promise<void>;
  updatingPaymentId: number | null;
}

export const DailyFulfillmentList: React.FC<DailyFulfillmentListProps> = ({
  items,
  isLoading,
  typeFilter,
  setTypeFilter,
  statusFilter,
  setStatusFilter,
  onUpdatePaymentStatus,
  updatingPaymentId,
}) => {
  const renderStatusBadge = (statusStr: string) => {
    const s = (statusStr || 'PENDING').toUpperCase();
    if (s === 'COMPLETED' || s === 'DELIVERED') return <Badge variant="success" size="sm">{s}</Badge>;
    if (s === 'CANCELLED') return <Badge variant="error" size="sm">{s}</Badge>;
    if (s === 'PREPARING' || s === 'READY' || s === 'OUT_FOR_DELIVERY') return <Badge variant="default" size="sm">{s.replace(/_/g, ' ')}</Badge>;
    return <Badge variant="warning" size="sm">{s}</Badge>;
  };

  return (
    <Card className="p-5 border-owner-border bg-white shadow-soft space-y-4">
      {/* Header and Filter Controls */}
      <div className="flex flex-col sm:flex-row sm:items-center justify-between pb-3 border-b border-owner-border gap-3">
        <div className="flex items-center gap-2">
          <div className="w-8 h-8 rounded-lg bg-brand-blush text-brand-plum flex items-center justify-center">
            <Truck className="w-4 h-4" />
          </div>
          <div>
            <h3 className="font-serif font-bold text-base text-owner-heading">Daily Fulfillment Command Center</h3>
            <p className="text-xs text-owner-muted">Physical delivery and counter pickup queue for selected date</p>
          </div>
        </div>

        {/* Filter Pills */}
        <div className="flex flex-wrap items-center gap-2">
          {/* Type Filter */}
          <div className="flex items-center rounded-xl border border-owner-border bg-owner-canvas/40 p-0.5 text-xs">
            <button
              type="button"
              onClick={() => setTypeFilter('ALL')}
              className={`px-2.5 py-1 rounded-lg font-medium transition-colors ${typeFilter === 'ALL' ? 'bg-white text-owner-heading shadow-xs' : 'text-owner-muted hover:text-owner-heading'}`}
            >
              All
            </button>
            <button
              type="button"
              onClick={() => setTypeFilter('DELIVERY')}
              className={`px-2.5 py-1 rounded-lg font-medium transition-colors ${typeFilter === 'DELIVERY' ? 'bg-white text-brand-plum font-bold shadow-xs' : 'text-owner-muted hover:text-owner-heading'}`}
            >
              Deliveries
            </button>
            <button
              type="button"
              onClick={() => setTypeFilter('PICKUP')}
              className={`px-2.5 py-1 rounded-lg font-medium transition-colors ${typeFilter === 'PICKUP' ? 'bg-white text-brand-plum font-bold shadow-xs' : 'text-owner-muted hover:text-owner-heading'}`}
            >
              Pickups
            </button>
          </div>

          {/* Status Filter */}
          <div className="flex items-center rounded-xl border border-owner-border bg-owner-canvas/40 p-0.5 text-xs">
            <button
              type="button"
              onClick={() => setStatusFilter('ALL')}
              className={`px-2.5 py-1 rounded-lg font-medium transition-colors ${statusFilter === 'ALL' ? 'bg-white text-owner-heading shadow-xs' : 'text-owner-muted hover:text-owner-heading'}`}
            >
              All Status
            </button>
            <button
              type="button"
              onClick={() => setStatusFilter('PENDING')}
              className={`px-2.5 py-1 rounded-lg font-medium transition-colors ${statusFilter === 'PENDING' ? 'bg-white text-amber-800 font-bold shadow-xs' : 'text-owner-muted hover:text-owner-heading'}`}
            >
              Pending Action
            </button>
            <button
              type="button"
              onClick={() => setStatusFilter('COMPLETED')}
              className={`px-2.5 py-1 rounded-lg font-medium transition-colors ${statusFilter === 'COMPLETED' ? 'bg-white text-emerald-800 font-bold shadow-xs' : 'text-owner-muted hover:text-owner-heading'}`}
            >
              Completed
            </button>
          </div>
        </div>
      </div>

      {/* Items List */}
      {isLoading ? (
        <div className="py-12 text-center text-xs text-owner-muted animate-pulse">
          Loading fulfillment schedule...
        </div>
      ) : items.length === 0 ? (
        <div className="text-center py-12 space-y-2">
          <div className="w-12 h-12 rounded-2xl bg-owner-canvas flex items-center justify-center mx-auto text-owner-muted border border-owner-border">
            <ShoppingBag className="w-6 h-6" />
          </div>
          <p className="text-xs font-bold text-owner-heading">No fulfillment orders matching current filters</p>
          <p className="text-[11px] text-owner-muted max-w-sm mx-auto">
            Try switching filters or navigate to another calendar date.
          </p>
        </div>
      ) : (
        <div className="space-y-3">
          {items.map((ord) => {
            const isCod = (ord.paymentMethod || '').toUpperCase() === 'COD' || (ord.paymentMethod || '').toUpperCase() === 'CASH_ON_DELIVERY';
            const isPaid = (ord.paymentStatus || '').toUpperCase() === 'PAID';

            return (
              <div
                key={ord.id}
                className="p-3.5 rounded-2xl border border-owner-border bg-owner-canvas/20 hover:bg-owner-canvas/50 transition-colors flex flex-col md:flex-row md:items-center justify-between gap-3 text-xs"
              >
                {/* Left: Order Info & Customer Details */}
                <div className="space-y-1.5 min-w-0">
                  <div className="flex flex-wrap items-center gap-2">
                    <Link
                      href="/dashboard/owner/orders"
                      className="font-mono font-bold text-owner-heading hover:text-brand-plum underline"
                    >
                      #{ord.orderNumber}
                    </Link>

                    <span className={`px-2 py-0.5 rounded-md text-[10px] font-bold flex items-center gap-1 ${ord.isDelivery ? 'bg-blue-50 text-blue-700 border border-blue-200' : 'bg-amber-50 text-amber-800 border border-amber-200'}`}>
                      {ord.isDelivery ? <Truck className="w-3 h-3" /> : <Store className="w-3 h-3" />}
                      <span>{ord.isDelivery ? 'Delivery' : 'Pickup'}</span>
                    </span>

                    <span className="px-2 py-0.5 rounded-md bg-white border border-owner-border text-[10px] font-bold text-brand-plum">
                      {ord.deliveryTimeSlot}
                    </span>

                    {renderStatusBadge(ord.orderStatus)}
                  </div>

                  {/* Customer & Items Summary */}
                  <div className="flex flex-wrap items-center gap-x-3 gap-y-1 text-owner-muted">
                    <span className="font-semibold text-owner-heading">
                      {ord.customerName}
                    </span>
                    {ord.customerPhone && (
                      <a
                        href={`tel:${ord.customerPhone}`}
                        className="inline-flex items-center gap-1 text-[11px] text-brand-plum hover:underline"
                      >
                        <Phone className="w-3 h-3" />
                        <span>{ord.customerPhone}</span>
                      </a>
                    )}
                    {ord.isDelivery && ord.deliveryAddress && (
                      <span className="inline-flex items-center gap-1 text-[11px] text-owner-muted truncate max-w-xs">
                        <MapPin className="w-3 h-3 shrink-0" />
                        <span className="truncate">{ord.deliveryAddress}</span>
                      </span>
                    )}
                  </div>

                  {/* Cake Summary Text & Cake Message */}
                  {ord.summaryText && (
                    <p className="text-[11px] text-owner-heading font-medium">
                      {ord.summaryText}
                    </p>
                  )}
                  {ord.cakeMessage && (
                    <p className="text-[11px] text-brand-plum italic">
                      &quot;{ord.cakeMessage}&quot;
                    </p>
                  )}
                </div>

                {/* Right: Payment, Amount & Actions */}
                <div className="flex flex-wrap items-center justify-between md:justify-end gap-3 shrink-0 pt-2 md:pt-0 border-t md:border-t-0 border-owner-border">
                  <div className="text-right">
                    <p className="font-bold text-sm text-owner-heading">
                      ₹{Number(ord.totalAmount).toLocaleString('en-IN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })}
                    </p>
                    <div className="mt-0.5">
                      {isCod ? (
                        <div className="flex items-center gap-1.5 justify-end">
                          <span className="text-[10px] font-bold text-amber-900 bg-amber-100 px-1.5 py-0.2 rounded border border-amber-300">
                            COD
                          </span>
                          <div className="relative">
                            <select
                              disabled={updatingPaymentId === ord.id}
                              value={isPaid ? 'PAID' : 'PENDING'}
                              onChange={(e) => onUpdatePaymentStatus(ord.id, e.target.value as 'PAID' | 'PENDING')}
                              className={`appearance-none pl-2 pr-5 py-0.5 text-[11px] font-bold rounded-lg border cursor-pointer focus:outline-none transition-colors disabled:opacity-50 ${isPaid ? 'bg-emerald-50 text-emerald-800 border-emerald-300' : 'bg-amber-50 text-amber-900 border-amber-300'}`}
                            >
                              <option value="PENDING">Pending</option>
                              <option value="PAID">Paid</option>
                            </select>
                            <ChevronDown className="absolute right-1 top-1/2 -translate-y-1/2 w-3 h-3 text-owner-muted pointer-events-none" />
                          </div>
                        </div>
                      ) : (
                        <span className={`inline-flex items-center gap-1 text-[11px] font-semibold ${isPaid ? 'text-emerald-700' : 'text-amber-800'}`}>
                          {isPaid ? <CheckCircle2 className="w-3 h-3 text-emerald-600" /> : <Clock className="w-3 h-3 text-amber-600" />}
                          <span>{isPaid ? 'Paid Online' : 'Online Pending'}</span>
                        </span>
                      )}
                    </div>
                  </div>

                  <Link href="/dashboard/owner/orders">
                    <Button size="sm" variant="outline" className="text-xs h-8">
                      Manage Order
                    </Button>
                  </Link>
                </div>
              </div>
            );
          })}
        </div>
      )}
    </Card>
  );
};
