'use client';

import React, { useCallback, useEffect, useState } from 'react';
import {
  ShoppingBag,
  Plus,
  Trash2,
  Eye,
  RefreshCw,
  ChevronLeft,
  ChevronRight,
  CheckCircle2,
} from 'lucide-react';
import { Card } from '@/components/ui/Card';
import { Button } from '@/components/ui/Button';
import { Badge } from '@/components/ui/Badge';
import { LoadingState } from '@/components/ui/LoadingState';
import { EmptyState } from '@/components/ui/EmptyState';
import { ErrorState } from '@/components/ui/ErrorState';
import { useToast } from '@/components/common/Toast';
import { posApi } from '@/lib/api/pos';
import { externalOrdersApi, getExternalOrderErrorMessage } from '@/lib/api/externalOrders';
import { PosProductOptionDTO } from '@/types/pos';
import {
  CreateExternalOrderRequest,
  ExternalCollectionSource,
  ExternalOrderChannel,
  ExternalOrderCollectionRequest,
  ExternalOrderEntryMode,
  ExternalOrderItemRequest,
  ExternalOrderPage,
  ExternalOrderResponse,
  ExternalPaymentMethod,
  ExternalPrepStatus,
} from '@/types/externalOrders';
import {
  ExternalOrderDetailModal,
  getPrepStatusVariant,
} from '@/components/owner/external-orders/ExternalOrderDetailModal';

const CHANNELS: ExternalOrderChannel[] = ['ZOMATO', 'SWIGGY', 'WHATSAPP', 'PHONE', 'WALK_IN', 'OTHER'];
const PAYMENT_METHODS: ExternalPaymentMethod[] = ['CASH', 'UPI', 'CARD', 'OTHER'];
const COLLECTION_SOURCES: ExternalCollectionSource[] = [
  'BAKERY_DIRECT',
  'ZOMATO',
  'SWIGGY',
  'ONLINE_GATEWAY',
  'AGGREGATOR',
  'OTHER_AGGREGATOR',
];
const PREP_STATUSES: ExternalPrepStatus[] = ['NEW', 'ACCEPTED', 'PREPARING', 'READY', 'COMPLETED', 'CANCELLED'];

interface CatalogLineDraft {
  key: string;
  productId: number;
  variantId: number | null;
  addonIds: number[];
  quantity: number;
  discountAmount: string;
}

interface CustomLineDraft {
  key: string;
  customItemName: string;
  quantity: number;
  unitPrice: string;
  discountAmount: string;
}

interface CollectionDraft {
  key: string;
  collectionSource: ExternalCollectionSource;
  paymentMethod: ExternalPaymentMethod;
  amount: string;
  paymentReference: string;
}

function formatInr(amount: number): string {
  return new Intl.NumberFormat('en-IN', {
    style: 'currency',
    currency: 'INR',
    minimumFractionDigits: 2,
    maximumFractionDigits: 2,
  }).format(amount);
}

function formatDateShort(iso: string): string {
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return iso;
  return d.toLocaleDateString('en-IN', { day: '2-digit', month: 'short', year: 'numeric' });
}

function makeIdempotencyKey(): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return `ext-ord-${crypto.randomUUID()}`;
  }
  return `ext-ord-${Date.now()}-${Math.random().toString(36).slice(2, 10)}`;
}

export default function OwnerExternalOrdersPage() {
  const toast = useToast();
  const [activeTab, setActiveTab] = useState<'list' | 'create'>('list');

  // Listing state
  const [ordersPage, setOrdersPage] = useState<ExternalOrderPage | null>(null);
  const [listLoading, setListLoading] = useState(true);
  const [listError, setListError] = useState<string | null>(null);
  const [page, setPage] = useState(0);
  const [channelFilter, setChannelFilter] = useState<ExternalOrderChannel | ''>('');
  const [prepFilter, setPrepFilter] = useState<ExternalPrepStatus | ''>('');
  const [fromDate, setFromDate] = useState('');
  const [toDate, setToDate] = useState('');

  // Detail modal state
  const [isDetailOpen, setIsDetailOpen] = useState(false);
  const [selectedOrderId, setSelectedOrderId] = useState<number | null>(null);
  const [detailOrder, setDetailOrder] = useState<ExternalOrderResponse | null>(null);
  const [detailLoading, setDetailLoading] = useState(false);
  const [detailError, setDetailError] = useState<string | null>(null);

  // Create form state
  const [entryMode, setEntryMode] = useState<ExternalOrderEntryMode>('QUICK_TOTAL');
  const [sourceChannel, setSourceChannel] = useState<ExternalOrderChannel>('ZOMATO');
  const [externalReference, setExternalReference] = useState('');
  const [customerName, setCustomerName] = useState('');
  const [customerPhone, setCustomerPhone] = useState('');
  const [fulfillmentType, setFulfillmentType] = useState('');
  const [notes, setNotes] = useState('');

  // Amounts
  const [grossAmount, setGrossAmount] = useState('');
  const [discountAmount, setDiscountAmount] = useState('0');
  const [deliveryCharge, setDeliveryCharge] = useState('0');
  const [taxAmount, setTaxAmount] = useState('');
  const [platformFeeAmount, setPlatformFeeAmount] = useState('0');
  const [gatewayFeeAmount, setGatewayFeeAmount] = useState('0');

  // Items
  const [products, setProducts] = useState<PosProductOptionDTO[]>([]);
  const [productsLoading, setProductsLoading] = useState(false);
  const [catalogLines, setCatalogLines] = useState<CatalogLineDraft[]>([]);
  const [customLines, setCustomLines] = useState<CustomLineDraft[]>([
    { key: 'cust-1', customItemName: '', quantity: 1, unitPrice: '', discountAmount: '0' },
  ]);

  // Independent collections
  const [collections, setCollections] = useState<CollectionDraft[]>([
    {
      key: 'col-1',
      collectionSource: 'ZOMATO',
      paymentMethod: 'OTHER',
      amount: '',
      paymentReference: '',
    },
  ]);

  const [formError, setFormError] = useState<string | null>(null);
  const [submitting, setSubmitting] = useState(false);
  const [idempotencyKey, setIdempotencyKey] = useState<string>(() => makeIdempotencyKey());
  const [createdOrder, setCreatedOrder] = useState<ExternalOrderResponse | null>(null);

  const fetchOrders = useCallback(async () => {
    setListLoading(true);
    setListError(null);
    try {
      const res = await externalOrdersApi.listExternalOrders({
        page,
        size: 20,
        channel: channelFilter,
        prepStatus: prepFilter,
        from: fromDate ? `${fromDate}T00:00:00Z` : undefined,
        to: toDate ? `${toDate}T23:59:59Z` : undefined,
      });
      setOrdersPage(res);
    } catch (err) {
      setListError(getExternalOrderErrorMessage(err, 'Failed to load external orders.'));
    } finally {
      setListLoading(false);
    }
  }, [page, channelFilter, prepFilter, fromDate, toDate]);

  useEffect(() => {
    fetchOrders();
  }, [fetchOrders]);

  useEffect(() => {
    if (activeTab === 'create' && products.length === 0 && !productsLoading) {
      setProductsLoading(true);
      posApi
        .listProducts()
        .then((res) => setProducts(Array.isArray(res) ? res : []))
        .catch(() => {})
        .finally(() => setProductsLoading(false));
    }
  }, [activeTab, products.length, productsLoading]);

  const openDetailModal = async (salesEntryId: number) => {
    setSelectedOrderId(salesEntryId);
    setIsDetailOpen(true);
    setDetailLoading(true);
    setDetailError(null);
    try {
      const data = await externalOrdersApi.getExternalOrder(salesEntryId);
      setDetailOrder(data);
    } catch (err) {
      setDetailError(getExternalOrderErrorMessage(err, 'Failed to load external order details.'));
    } finally {
      setDetailLoading(false);
    }
  };

  const handleOrderUpdated = (updated: ExternalOrderResponse) => {
    setDetailOrder(updated);
    setOrdersPage((prev) =>
      prev
        ? {
            ...prev,
            content: prev.content.map((o) => (o.salesEntryId === updated.salesEntryId ? updated : o)),
          }
        : prev
    );
  };

  const handleAddCatalogLine = () => {
    if (products.length === 0) return;
    const first = products[0];
    setCatalogLines((prev) => [
      ...prev,
      {
        key: `cat-${Date.now()}-${prev.length}`,
        productId: first.id,
        variantId: first.variants?.[0]?.id ?? null,
        addonIds: [],
        quantity: 1,
        discountAmount: '0',
      },
    ]);
  };

  const handleAddCustomLine = () => {
    setCustomLines((prev) => [
      ...prev,
      {
        key: `cust-${Date.now()}-${prev.length}`,
        customItemName: '',
        quantity: 1,
        unitPrice: '',
        discountAmount: '0',
      },
    ]);
  };

  const handleAddCollection = () => {
    setCollections((prev) => [
      ...prev,
      {
        key: `col-${Date.now()}-${prev.length}`,
        collectionSource: 'BAKERY_DIRECT',
        paymentMethod: 'CASH',
        amount: '',
        paymentReference: '',
      },
    ]);
  };

  const handleCreateSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (submitting) return;
    setFormError(null);
    setCreatedOrder(null);

    // Client-side structural validation (server remains authoritative for all financial math)
    const itemsPayload: ExternalOrderItemRequest[] = [];
    if (entryMode === 'QUICK_TOTAL') {
      const parsedGross = Number(grossAmount);
      if (!grossAmount || Number.isNaN(parsedGross) || parsedGross <= 0) {
        setFormError('Gross amount must be greater than zero for Summary / Quick Total orders.');
        return;
      }
    } else if (entryMode === 'ITEMIZED_CATALOG') {
      if (catalogLines.length === 0) {
        setFormError('Please add at least one catalog item.');
        return;
      }
      for (const line of catalogLines) {
        if (!line.productId || line.quantity < 1) {
          setFormError('Each catalog item requires a valid product and quantity >= 1.');
          return;
        }
        itemsPayload.push({
          productId: line.productId,
          variantId: line.variantId,
          addonIds: line.addonIds,
          quantity: line.quantity,
          discountAmount: Number(line.discountAmount || 0),
        });
      }
    } else if (entryMode === 'ITEMIZED_CUSTOM') {
      if (customLines.length === 0) {
        setFormError('Please add at least one custom item.');
        return;
      }
      for (const line of customLines) {
        const price = Number(line.unitPrice);
        if (!line.customItemName.trim()) {
          setFormError('Each custom item requires an item name.');
          return;
        }
        if (Number.isNaN(price) || price <= 0 || line.quantity < 1) {
          setFormError('Each custom item requires a positive unit price and quantity >= 1.');
          return;
        }
        itemsPayload.push({
          customItemName: line.customItemName.trim(),
          quantity: line.quantity,
          unitPrice: price,
          discountAmount: Number(line.discountAmount || 0),
        });
      }
    }

    const colPayload: ExternalOrderCollectionRequest[] = [];
    for (const c of collections) {
      if (c.amount === '' || Number(c.amount) === 0) continue;
      const amt = Number(c.amount);
      if (Number.isNaN(amt) || amt < 0) {
        setFormError('Collection amounts must be zero or positive.');
        return;
      }
      colPayload.push({
        collectionSource: c.collectionSource,
        paymentMethod: c.paymentMethod,
        amount: amt,
        paymentReference: c.paymentReference.trim() || undefined,
      });
    }

    const payload: CreateExternalOrderRequest = {
      sourceChannel,
      orderEntryMode: entryMode,
      externalReference: externalReference.trim() || undefined,
      idempotencyKey,
      grossAmount: entryMode === 'QUICK_TOTAL' ? Number(grossAmount) : undefined,
      discountAmount: Number(discountAmount || 0),
      deliveryCharge: Number(deliveryCharge || 0),
      taxAmount: taxAmount !== '' ? Number(taxAmount) : null,
      platformFeeAmount: Number(platformFeeAmount || 0),
      gatewayFeeAmount: Number(gatewayFeeAmount || 0),
      customerName: customerName.trim() || undefined,
      customerPhone: customerPhone.trim() || undefined,
      fulfillmentType: fulfillmentType.trim() || undefined,
      notes: notes.trim() || undefined,
      items: itemsPayload.length > 0 ? itemsPayload : undefined,
      collections: colPayload.length > 0 ? colPayload : undefined,
    };

    setSubmitting(true);
    try {
      const created = await externalOrdersApi.createExternalOrder(payload);
      setCreatedOrder(created);
      setIdempotencyKey(makeIdempotencyKey());
      toast.success(`External order #${created.salesEntryId} recorded.`);
      fetchOrders();
    } catch (err) {
      const msg = getExternalOrderErrorMessage(err, 'Failed to create external order.');
      setFormError(msg);
      toast.error(msg);
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <div className="space-y-6 max-w-7xl">
      {/* Header */}
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-4 bg-white p-6 rounded-3xl border border-owner-border shadow-soft">
        <div className="space-y-1">
          <div className="inline-flex items-center gap-1.5 px-2.5 py-0.5 rounded-full bg-brand-blush text-brand-plum text-[11px] font-semibold">
            <ShoppingBag className="w-3.5 h-3.5" />
            <span>External Channels & Kitchen Prep</span>
          </div>
          <h1 className="text-2xl font-bold font-serif text-owner-heading tracking-tight">
            Manual External Orders
          </h1>
          <p className="text-xs text-owner-muted">
            Record Zomato, Swiggy, WhatsApp, phone, or walk-in external orders into the unified sales ledger
          </p>
        </div>

        <div className="inline-flex p-1 rounded-2xl bg-owner-canvas border border-owner-border self-start sm:self-auto">
          <button
            type="button"
            onClick={() => setActiveTab('list')}
            className={`px-4 py-2 rounded-xl text-xs font-bold transition-all cursor-pointer ${
              activeTab === 'list'
                ? 'bg-brand-plum text-white shadow-soft'
                : 'text-owner-muted hover:text-owner-heading'
            }`}
          >
            Orders & Prep ({ordersPage?.totalElements ?? 0})
          </button>
          <button
            type="button"
            onClick={() => setActiveTab('create')}
            className={`px-4 py-2 rounded-xl text-xs font-bold transition-all cursor-pointer flex items-center gap-1.5 ${
              activeTab === 'create'
                ? 'bg-brand-plum text-white shadow-soft'
                : 'text-owner-muted hover:text-owner-heading'
            }`}
          >
            <Plus className="w-3.5 h-3.5" />
            <span>New External Order</span>
          </button>
        </div>
      </div>

      {activeTab === 'list' ? (
        <div className="space-y-4">
          {/* Filter Bar */}
          <Card className="p-4">
            <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-5 gap-3 items-end">
              <div>
                <label htmlFor="filter-channel" className="block text-[11px] font-semibold text-owner-muted mb-1">
                  Channel
                </label>
                <select
                  id="filter-channel"
                  value={channelFilter}
                  onChange={(e) => {
                    setChannelFilter(e.target.value as ExternalOrderChannel | '');
                    setPage(0);
                  }}
                  className="w-full px-3 py-2 rounded-xl border border-owner-border bg-white text-xs text-owner-heading"
                >
                  <option value="">All Channels</option>
                  {CHANNELS.map((c) => (
                    <option key={c} value={c}>{c}</option>
                  ))}
                </select>
              </div>
              <div>
                <label htmlFor="filter-prep" className="block text-[11px] font-semibold text-owner-muted mb-1">
                  Prep Status
                </label>
                <select
                  id="filter-prep"
                  value={prepFilter}
                  onChange={(e) => {
                    setPrepFilter(e.target.value as ExternalPrepStatus | '');
                    setPage(0);
                  }}
                  className="w-full px-3 py-2 rounded-xl border border-owner-border bg-white text-xs text-owner-heading"
                >
                  <option value="">All Statuses</option>
                  {PREP_STATUSES.map((s) => (
                    <option key={s} value={s}>{s}</option>
                  ))}
                </select>
              </div>
              <div>
                <label htmlFor="filter-from" className="block text-[11px] font-semibold text-owner-muted mb-1">
                  From Date
                </label>
                <input
                  id="filter-from"
                  type="date"
                  value={fromDate}
                  onChange={(e) => {
                    setFromDate(e.target.value);
                    setPage(0);
                  }}
                  className="w-full px-3 py-2 rounded-xl border border-owner-border bg-white text-xs text-owner-heading"
                />
              </div>
              <div>
                <label htmlFor="filter-to" className="block text-[11px] font-semibold text-owner-muted mb-1">
                  To Date
                </label>
                <input
                  id="filter-to"
                  type="date"
                  value={toDate}
                  onChange={(e) => {
                    setToDate(e.target.value);
                    setPage(0);
                  }}
                  className="w-full px-3 py-2 rounded-xl border border-owner-border bg-white text-xs text-owner-heading"
                />
              </div>
              <div className="flex gap-2">
                <Button
                  type="button"
                  variant="outline"
                  size="sm"
                  onClick={() => {
                    setChannelFilter('');
                    setPrepFilter('');
                    setFromDate('');
                    setToDate('');
                    setPage(0);
                  }}
                >
                  Reset
                </Button>
                <Button type="button" variant="outline" size="sm" onClick={fetchOrders} className="gap-1">
                  <RefreshCw className="w-3.5 h-3.5" />
                  Refresh
                </Button>
              </div>
            </div>
          </Card>

          {/* Table */}
          <Card className="overflow-hidden">
            {listLoading ? (
              <div className="py-12">
                <LoadingState message="Loading external orders..." />
              </div>
            ) : listError ? (
              <div className="p-6">
                <ErrorState title="Failed to load external orders" message={listError} onRetry={fetchOrders} />
              </div>
            ) : !ordersPage || ordersPage.content.length === 0 ? (
              <div className="p-10">
                <EmptyState
                  title="No external orders found"
                  description="Record a manual external order from Zomato, Swiggy, WhatsApp, or phone to track kitchen prep and settlements."
                  action={
                    <Button size="sm" onClick={() => setActiveTab('create')}>
                      Record External Order
                    </Button>
                  }
                />
              </div>
            ) : (
              <>
                <div className="overflow-x-auto">
                  <table className="w-full text-left text-xs">
                    <thead>
                      <tr className="border-b border-owner-border bg-owner-canvas/50 text-owner-muted uppercase tracking-wider font-semibold">
                        <th className="py-3 px-4">Order / Ref</th>
                        <th className="py-3 px-4">Channel</th>
                        <th className="py-3 px-4">Prep Status</th>
                        <th className="py-3 px-4">Customer</th>
                        <th className="py-3 px-4">Collections</th>
                        <th className="py-3 px-4 text-right">Payable / Net</th>
                        <th className="py-3 px-4 text-right">Actions</th>
                      </tr>
                    </thead>
                    <tbody className="divide-y divide-owner-border">
                      {ordersPage.content.map((order) => (
                        <tr key={order.salesEntryId} className="hover:bg-owner-canvas/30">
                          <td className="py-3 px-4">
                            <div className="font-semibold text-owner-heading">#{order.salesEntryId}</div>
                            <div className="text-[11px] font-mono text-owner-muted">
                              {order.externalReference || formatDateShort(order.saleDate)}
                            </div>
                          </td>
                          <td className="py-3 px-4">
                            <Badge variant="default" size="sm">{order.sourceChannel}</Badge>
                          </td>
                          <td className="py-3 px-4">
                            <Badge variant={getPrepStatusVariant(order.fulfillment?.prepStatus)} size="sm">
                              {order.fulfillment?.prepStatus || 'NEW'}
                            </Badge>
                          </td>
                          <td className="py-3 px-4">
                            <div className="text-owner-heading font-medium">{order.customerName || '—'}</div>
                            <div className="text-[11px] text-owner-muted">{order.customerPhone || ''}</div>
                          </td>
                          <td className="py-3 px-4">
                            {order.collections && order.collections.length > 0 ? (
                              <div className="space-y-0.5">
                                {order.collections.map((c) => (
                                  <div key={c.id} className="text-[11px]">
                                    <span className="font-medium text-owner-heading">{c.collectionSource}</span>{' '}
                                    <span className="text-owner-muted">({c.paymentMethod})</span>:{' '}
                                    <span className="font-semibold">{formatInr(c.amount)}</span>
                                  </div>
                                ))}
                              </div>
                            ) : (
                              <span className="text-owner-muted">Unpaid</span>
                            )}
                          </td>
                          <td className="py-3 px-4 text-right">
                            <div className="font-bold text-brand-espresso">{formatInr(order.customerPayable)}</div>
                            <div className="text-[11px] text-owner-muted">Net: {formatInr(order.netRevenue)}</div>
                          </td>
                          <td className="py-3 px-4 text-right">
                            <Button
                              size="sm"
                              variant="outline"
                              onClick={() => openDetailModal(order.salesEntryId)}
                              className="gap-1"
                            >
                              <Eye className="w-3.5 h-3.5" />
                              Details
                            </Button>
                          </td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>

                {/* Pagination */}
                <div className="flex items-center justify-between px-4 py-3 border-t border-owner-border bg-owner-canvas/30 text-xs">
                  <span className="text-owner-muted">
                    Page <strong>{ordersPage.number + 1}</strong> of <strong>{Math.max(ordersPage.totalPages, 1)}</strong>{' '}
                    ({ordersPage.totalElements} orders)
                  </span>
                  <div className="flex gap-1.5">
                    <Button
                      size="sm"
                      variant="outline"
                      disabled={ordersPage.first}
                      onClick={() => setPage((p) => Math.max(0, p - 1))}
                    >
                      <ChevronLeft className="w-3.5 h-3.5" /> Prev
                    </Button>
                    <Button
                      size="sm"
                      variant="outline"
                      disabled={ordersPage.last}
                      onClick={() => setPage((p) => p + 1)}
                    >
                      Next <ChevronRight className="w-3.5 h-3.5" />
                    </Button>
                  </div>
                </div>
              </>
            )}
          </Card>
        </div>
      ) : (
        <form onSubmit={handleCreateSubmit} className="space-y-6">
          {formError && (
            <div role="alert" className="p-4 rounded-2xl bg-rose-50 border border-rose-200 text-rose-800 text-xs font-medium">
              {formError}
            </div>
          )}

          {createdOrder && (
            <div className="p-4 rounded-2xl bg-emerald-50 border border-emerald-200 text-emerald-900 text-xs flex flex-col sm:flex-row sm:items-center justify-between gap-3">
              <div className="flex items-start gap-2.5">
                <CheckCircle2 className="w-4 h-4 text-emerald-600 shrink-0 mt-0.5" />
                <div>
                  <p className="font-bold">
                    External Order #{createdOrder.salesEntryId} Recorded ({createdOrder.sourceChannel})
                  </p>
                  <p className="mt-0.5">
                    Server Payable: <strong>{formatInr(createdOrder.customerPayable)}</strong> • Collected:{' '}
                    <strong>{formatInr(createdOrder.collectedAmount)}</strong> • Net Revenue:{' '}
                    <strong>{formatInr(createdOrder.netRevenue)}</strong> • Expected Aggregator Settlement:{' '}
                    <strong>{formatInr(createdOrder.expectedAggregatorSettlement)}</strong>
                  </p>
                </div>
              </div>
              <Button size="sm" variant="outline" type="button" onClick={() => openDetailModal(createdOrder.salesEntryId)}>
                View Order
              </Button>
            </div>
          )}

          {/* Entry Mode & Channel */}
          <Card className="p-6 space-y-4">
            <h2 className="font-serif font-bold text-lg text-owner-heading">1. Channel & Entry Mode</h2>
            <div className="grid grid-cols-1 md:grid-cols-3 gap-4">
              <div>
                <label htmlFor="order-channel" className="block text-xs font-semibold text-owner-heading mb-1">
                  Source Channel
                </label>
                <select
                  id="order-channel"
                  value={sourceChannel}
                  onChange={(e) => setSourceChannel(e.target.value as ExternalOrderChannel)}
                  className="w-full px-3 py-2 rounded-xl border border-owner-border bg-white text-xs text-owner-heading"
                >
                  {CHANNELS.map((c) => (
                    <option key={c} value={c}>{c}</option>
                  ))}
                </select>
              </div>

              <div>
                <label htmlFor="order-entry-mode" className="block text-xs font-semibold text-owner-heading mb-1">
                  Order Entry Mode
                </label>
                <select
                  id="order-entry-mode"
                  value={entryMode}
                  onChange={(e) => setEntryMode(e.target.value as ExternalOrderEntryMode)}
                  className="w-full px-3 py-2 rounded-xl border border-owner-border bg-white text-xs text-owner-heading"
                >
                  <option value="QUICK_TOTAL">Summary / Quick Total (QUICK_TOTAL)</option>
                  <option value="ITEMIZED_CATALOG">Catalog Items (ITEMIZED_CATALOG)</option>
                  <option value="ITEMIZED_CUSTOM">Custom Items (ITEMIZED_CUSTOM)</option>
                </select>
              </div>

              <div>
                <label htmlFor="external-ref" className="block text-xs font-semibold text-owner-heading mb-1">
                  External Reference (Optional)
                </label>
                <input
                  id="external-ref"
                  type="text"
                  maxLength={128}
                  placeholder="e.g. ZOM-987654"
                  value={externalReference}
                  onChange={(e) => setExternalReference(e.target.value)}
                  className="w-full px-3 py-2 rounded-xl border border-owner-border bg-white text-xs text-owner-heading"
                />
              </div>
            </div>

            <div className="grid grid-cols-1 md:grid-cols-4 gap-4">
              <div>
                <label htmlFor="customer-name" className="block text-xs font-semibold text-owner-heading mb-1">
                  Customer Name
                </label>
                <input
                  id="customer-name"
                  type="text"
                  maxLength={120}
                  value={customerName}
                  onChange={(e) => setCustomerName(e.target.value)}
                  className="w-full px-3 py-2 rounded-xl border border-owner-border bg-white text-xs text-owner-heading"
                />
              </div>
              <div>
                <label htmlFor="customer-phone" className="block text-xs font-semibold text-owner-heading mb-1">
                  Customer Phone
                </label>
                <input
                  id="customer-phone"
                  type="text"
                  maxLength={32}
                  value={customerPhone}
                  onChange={(e) => setCustomerPhone(e.target.value)}
                  className="w-full px-3 py-2 rounded-xl border border-owner-border bg-white text-xs text-owner-heading"
                />
              </div>
              <div>
                <label htmlFor="fulfillment-type" className="block text-xs font-semibold text-owner-heading mb-1">
                  Fulfillment Type
                </label>
                <input
                  id="fulfillment-type"
                  type="text"
                  maxLength={32}
                  placeholder="e.g. DELIVERY / PICKUP"
                  value={fulfillmentType}
                  onChange={(e) => setFulfillmentType(e.target.value)}
                  className="w-full px-3 py-2 rounded-xl border border-owner-border bg-white text-xs text-owner-heading"
                />
              </div>
              <div>
                <label htmlFor="order-notes" className="block text-xs font-semibold text-owner-heading mb-1">
                  Order Notes
                </label>
                <input
                  id="order-notes"
                  type="text"
                  maxLength={500}
                  value={notes}
                  onChange={(e) => setNotes(e.target.value)}
                  className="w-full px-3 py-2 rounded-xl border border-owner-border bg-white text-xs text-owner-heading"
                />
              </div>
            </div>
          </Card>

          {/* Items or Gross Amount */}
          <Card className="p-6 space-y-4">
            <div className="flex items-center justify-between">
              <h2 className="font-serif font-bold text-lg text-owner-heading">
                2. {entryMode === 'QUICK_TOTAL' ? 'Summary Amounts' : 'Order Items'}
              </h2>
              {entryMode === 'ITEMIZED_CATALOG' && (
                <Button type="button" size="sm" variant="outline" onClick={handleAddCatalogLine} disabled={products.length === 0}>
                  <Plus className="w-3.5 h-3.5 mr-1" /> Add Catalog Item
                </Button>
              )}
              {entryMode === 'ITEMIZED_CUSTOM' && (
                <Button type="button" size="sm" variant="outline" onClick={handleAddCustomLine}>
                  <Plus className="w-3.5 h-3.5 mr-1" /> Add Custom Item
                </Button>
              )}
            </div>

            {entryMode === 'QUICK_TOTAL' ? (
              <div className="grid grid-cols-1 sm:grid-cols-3 gap-4">
                <div>
                  <label htmlFor="gross-amount" className="block text-xs font-semibold text-owner-heading mb-1">
                    Gross Amount (₹) *
                  </label>
                  <input
                    id="gross-amount"
                    type="number"
                    step="0.01"
                    min="0.01"
                    value={grossAmount}
                    onChange={(e) => setGrossAmount(e.target.value)}
                    className="w-full px-3 py-2 rounded-xl border border-owner-border bg-white text-xs text-owner-heading"
                  />
                </div>
              </div>
            ) : entryMode === 'ITEMIZED_CATALOG' ? (
              <div className="space-y-3">
                {productsLoading ? (
                  <LoadingState message="Loading bakery catalog..." />
                ) : products.length === 0 ? (
                  <p className="text-xs text-owner-muted">No active catalog products available. Use Custom Items or Quick Total.</p>
                ) : catalogLines.length === 0 ? (
                  <p className="text-xs text-owner-muted">Click &ldquo;Add Catalog Item&rdquo; to select products (server computes authoritative unit prices).</p>
                ) : (
                  catalogLines.map((line) => {
                    const prod = products.find((p) => p.id === line.productId);
                    return (
                      <div key={line.key} className="grid grid-cols-1 md:grid-cols-5 gap-3 p-3 rounded-xl border border-owner-border bg-owner-canvas/30 items-end">
                        <div className="md:col-span-2">
                          <label className="block text-[11px] font-semibold text-owner-muted mb-1">Product</label>
                          <select
                            aria-label="Catalog Product"
                            value={line.productId}
                            onChange={(e) => {
                              const pid = Number(e.target.value);
                              const nextProd = products.find((p) => p.id === pid);
                              setCatalogLines((prev) =>
                                prev.map((l) =>
                                  l.key === line.key
                                    ? { ...l, productId: pid, variantId: nextProd?.variants?.[0]?.id ?? null, addonIds: [] }
                                    : l
                                )
                              );
                            }}
                            className="w-full px-3 py-2 rounded-lg border border-owner-border bg-white text-xs"
                          >
                            {products.map((p) => (
                              <option key={p.id} value={p.id}>
                                {p.name} (₹{p.price})
                              </option>
                            ))}
                          </select>
                        </div>
                        <div>
                          <label className="block text-[11px] font-semibold text-owner-muted mb-1">Variant</label>
                          <select
                            aria-label="Product Variant"
                            value={line.variantId ?? ''}
                            onChange={(e) => {
                              const vid = e.target.value ? Number(e.target.value) : null;
                              setCatalogLines((prev) => prev.map((l) => (l.key === line.key ? { ...l, variantId: vid } : l)));
                            }}
                            className="w-full px-3 py-2 rounded-lg border border-owner-border bg-white text-xs"
                          >
                            <option value="">Default</option>
                            {prod?.variants?.map((v) => (
                              <option key={v.id} value={v.id}>
                                {v.name} (₹{v.price})
                              </option>
                            ))}
                          </select>
                        </div>
                        <div>
                          <label className="block text-[11px] font-semibold text-owner-muted mb-1">Qty</label>
                          <input
                            aria-label="Catalog Item Quantity"
                            type="number"
                            min={1}
                            value={line.quantity}
                            onChange={(e) => {
                              const qty = Math.max(1, Number(e.target.value) || 1);
                              setCatalogLines((prev) => prev.map((l) => (l.key === line.key ? { ...l, quantity: qty } : l)));
                            }}
                            className="w-full px-3 py-2 rounded-lg border border-owner-border bg-white text-xs"
                          />
                        </div>
                        <div className="flex gap-2 items-end">
                          <div className="flex-1">
                            <label className="block text-[11px] font-semibold text-owner-muted mb-1">Discount</label>
                            <input
                              aria-label="Catalog Item Discount"
                              type="number"
                              min="0"
                              step="0.01"
                              value={line.discountAmount}
                              onChange={(e) =>
                                setCatalogLines((prev) =>
                                  prev.map((l) => (l.key === line.key ? { ...l, discountAmount: e.target.value } : l))
                                )
                              }
                              className="w-full px-3 py-2 rounded-lg border border-owner-border bg-white text-xs"
                            />
                          </div>
                          <Button
                            type="button"
                            size="sm"
                            variant="outline"
                            onClick={() => setCatalogLines((prev) => prev.filter((l) => l.key !== line.key))}
                          >
                            <Trash2 className="w-3.5 h-3.5 text-rose-600" />
                          </Button>
                        </div>
                      </div>
                    );
                  })
                )}
              </div>
            ) : (
              <div className="space-y-3">
                {customLines.map((line) => (
                  <div key={line.key} className="grid grid-cols-1 md:grid-cols-5 gap-3 p-3 rounded-xl border border-owner-border bg-owner-canvas/30 items-end">
                    <div className="md:col-span-2">
                      <label className="block text-[11px] font-semibold text-owner-muted mb-1">Custom Item Name *</label>
                      <input
                        aria-label="Custom Item Name"
                        type="text"
                        maxLength={255}
                        placeholder="e.g. Custom Truffle Jar"
                        value={line.customItemName}
                        onChange={(e) =>
                          setCustomLines((prev) =>
                            prev.map((l) => (l.key === line.key ? { ...l, customItemName: e.target.value } : l))
                          )
                        }
                        className="w-full px-3 py-2 rounded-lg border border-owner-border bg-white text-xs"
                      />
                    </div>
                    <div>
                      <label className="block text-[11px] font-semibold text-owner-muted mb-1">Unit Price (₹) *</label>
                      <input
                        aria-label="Custom Unit Price"
                        type="number"
                        step="0.01"
                        min="0.01"
                        value={line.unitPrice}
                        onChange={(e) =>
                          setCustomLines((prev) =>
                            prev.map((l) => (l.key === line.key ? { ...l, unitPrice: e.target.value } : l))
                          )
                        }
                        className="w-full px-3 py-2 rounded-lg border border-owner-border bg-white text-xs"
                      />
                    </div>
                    <div>
                      <label className="block text-[11px] font-semibold text-owner-muted mb-1">Qty *</label>
                      <input
                        aria-label="Custom Item Quantity"
                        type="number"
                        min={1}
                        value={line.quantity}
                        onChange={(e) =>
                          setCustomLines((prev) =>
                            prev.map((l) => (l.key === line.key ? { ...l, quantity: Math.max(1, Number(e.target.value) || 1) } : l))
                          )
                        }
                        className="w-full px-3 py-2 rounded-lg border border-owner-border bg-white text-xs"
                      />
                    </div>
                    <div className="flex gap-2 items-end">
                      <div className="flex-1">
                        <label className="block text-[11px] font-semibold text-owner-muted mb-1">Discount</label>
                        <input
                          aria-label="Custom Item Discount"
                          type="number"
                          min="0"
                          step="0.01"
                          value={line.discountAmount}
                          onChange={(e) =>
                            setCustomLines((prev) =>
                              prev.map((l) => (l.key === line.key ? { ...l, discountAmount: e.target.value } : l))
                            )
                          }
                          className="w-full px-3 py-2 rounded-lg border border-owner-border bg-white text-xs"
                        />
                      </div>
                      {customLines.length > 1 && (
                        <Button
                          type="button"
                          size="sm"
                          variant="outline"
                          onClick={() => setCustomLines((prev) => prev.filter((l) => l.key !== line.key))}
                        >
                          <Trash2 className="w-3.5 h-3.5 text-rose-600" />
                        </Button>
                      )}
                    </div>
                  </div>
                ))}
              </div>
            )}

            {/* Charges & Fees */}
            <div className="grid grid-cols-2 sm:grid-cols-5 gap-3 pt-4 border-t border-owner-border">
              <div>
                <label htmlFor="order-discount" className="block text-[11px] font-semibold text-owner-muted mb-1">Order Discount (₹)</label>
                <input id="order-discount" type="number" min="0" step="0.01" value={discountAmount} onChange={(e) => setDiscountAmount(e.target.value)} className="w-full px-3 py-2 rounded-xl border border-owner-border bg-white text-xs" />
              </div>
              <div>
                <label htmlFor="order-delivery" className="block text-[11px] font-semibold text-owner-muted mb-1">Delivery Charge (₹)</label>
                <input id="order-delivery" type="number" min="0" step="0.01" value={deliveryCharge} onChange={(e) => setDeliveryCharge(e.target.value)} className="w-full px-3 py-2 rounded-xl border border-owner-border bg-white text-xs" />
              </div>
              <div>
                <label htmlFor="order-tax" className="block text-[11px] font-semibold text-owner-muted mb-1">Tax Amount (₹)</label>
                <input id="order-tax" type="number" min="0" step="0.01" placeholder="Optional" value={taxAmount} onChange={(e) => setTaxAmount(e.target.value)} className="w-full px-3 py-2 rounded-xl border border-owner-border bg-white text-xs" />
              </div>
              <div>
                <label htmlFor="platform-fee" className="block text-[11px] font-semibold text-owner-muted mb-1">Platform Fee (₹)</label>
                <input id="platform-fee" type="number" min="0" step="0.01" value={platformFeeAmount} onChange={(e) => setPlatformFeeAmount(e.target.value)} className="w-full px-3 py-2 rounded-xl border border-owner-border bg-white text-xs" />
              </div>
              <div>
                <label htmlFor="gateway-fee" className="block text-[11px] font-semibold text-owner-muted mb-1">Gateway Fee (₹)</label>
                <input id="gateway-fee" type="number" min="0" step="0.01" value={gatewayFeeAmount} onChange={(e) => setGatewayFeeAmount(e.target.value)} className="w-full px-3 py-2 rounded-xl border border-owner-border bg-white text-xs" />
              </div>
            </div>
          </Card>

          {/* Independent Collections */}
          <Card className="p-6 space-y-4">
            <div className="flex items-center justify-between">
              <div>
                <h2 className="font-serif font-bold text-lg text-owner-heading">3. Payment Collections</h2>
                <p className="text-[11px] text-owner-muted">
                  Collection Source (who collected) and Payment Method (how paid) are tracked independently
                </p>
              </div>
              <Button type="button" size="sm" variant="outline" onClick={handleAddCollection}>
                <Plus className="w-3.5 h-3.5 mr-1" /> Add Split Collection
              </Button>
            </div>

            <div className="space-y-3">
              {collections.map((col, idx) => (
                <div key={col.key} className="grid grid-cols-1 md:grid-cols-5 gap-3 p-3 rounded-xl border border-owner-border bg-owner-canvas/30 items-end">
                  <div>
                    <label htmlFor={`col-source-${idx}`} className="block text-[11px] font-semibold text-owner-muted mb-1">
                      Collection Source
                    </label>
                    <select
                      id={`col-source-${idx}`}
                      value={col.collectionSource}
                      onChange={(e) =>
                        setCollections((prev) =>
                          prev.map((c) =>
                            c.key === col.key ? { ...c, collectionSource: e.target.value as ExternalCollectionSource } : c
                          )
                        )
                      }
                      className="w-full px-3 py-2 rounded-lg border border-owner-border bg-white text-xs"
                    >
                      {COLLECTION_SOURCES.map((s) => (
                        <option key={s} value={s}>{s}</option>
                      ))}
                    </select>
                  </div>
                  <div>
                    <label htmlFor={`col-method-${idx}`} className="block text-[11px] font-semibold text-owner-muted mb-1">
                      Payment Method
                    </label>
                    <select
                      id={`col-method-${idx}`}
                      value={col.paymentMethod}
                      onChange={(e) =>
                        setCollections((prev) =>
                          prev.map((c) =>
                            c.key === col.key ? { ...c, paymentMethod: e.target.value as ExternalPaymentMethod } : c
                          )
                        )
                      }
                      className="w-full px-3 py-2 rounded-lg border border-owner-border bg-white text-xs"
                    >
                      {PAYMENT_METHODS.map((m) => (
                        <option key={m} value={m}>{m}</option>
                      ))}
                    </select>
                  </div>
                  <div>
                    <label htmlFor={`col-amount-${idx}`} className="block text-[11px] font-semibold text-owner-muted mb-1">
                      Amount (₹)
                    </label>
                    <input
                      id={`col-amount-${idx}`}
                      type="number"
                      min="0"
                      step="0.01"
                      placeholder="0.00"
                      value={col.amount}
                      onChange={(e) =>
                        setCollections((prev) =>
                          prev.map((c) => (c.key === col.key ? { ...c, amount: e.target.value } : c))
                        )
                      }
                      className="w-full px-3 py-2 rounded-lg border border-owner-border bg-white text-xs"
                    />
                  </div>
                  <div>
                    <label htmlFor={`col-ref-${idx}`} className="block text-[11px] font-semibold text-owner-muted mb-1">
                      Payment Reference
                    </label>
                    <input
                      id={`col-ref-${idx}`}
                      type="text"
                      maxLength={128}
                      value={col.paymentReference}
                      onChange={(e) =>
                        setCollections((prev) =>
                          prev.map((c) => (c.key === col.key ? { ...c, paymentReference: e.target.value } : c))
                        )
                      }
                      className="w-full px-3 py-2 rounded-lg border border-owner-border bg-white text-xs"
                    />
                  </div>
                  <div className="flex justify-end">
                    {collections.length > 1 && (
                      <Button
                        type="button"
                        size="sm"
                        variant="outline"
                        onClick={() => setCollections((prev) => prev.filter((c) => c.key !== col.key))}
                      >
                        <Trash2 className="w-3.5 h-3.5 text-rose-600" />
                      </Button>
                    )}
                  </div>
                </div>
              ))}
            </div>
          </Card>

          <div className="flex justify-end gap-3">
            <Button type="submit" size="lg" isLoading={submitting} disabled={submitting}>
              Record External Order
            </Button>
          </div>
        </form>
      )}

      <ExternalOrderDetailModal
        isOpen={isDetailOpen}
        onClose={() => setIsDetailOpen(false)}
        order={detailOrder}
        loading={detailLoading}
        error={detailError}
        onRetry={selectedOrderId ? () => openDetailModal(selectedOrderId) : undefined}
        onUpdated={handleOrderUpdated}
      />
    </div>
  );
}
