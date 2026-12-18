'use client';

import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  Calculator,
  Plus,
  Trash2,
  Search,
  Eye,
  ChevronLeft,
  ChevronRight,
  ShoppingBag,
} from 'lucide-react';
import { Card } from '@/components/ui/Card';
import { Button } from '@/components/ui/Button';
import { Badge } from '@/components/ui/Badge';
import { LoadingState } from '@/components/ui/LoadingState';
import { EmptyState } from '@/components/ui/EmptyState';
import { ErrorState } from '@/components/ui/ErrorState';
import { useToast } from '@/components/common/Toast';
import { posApi, getPosErrorMessage } from '@/lib/api/pos';
import {
  PosEntryMode,
  PosPaymentMethod,
  PosProductOptionDTO,
  PosSaleDetailDTO,
  PosSalesPage,
  PosSourceChannel,
} from '@/types/pos';
import { PosSaleDetailModal } from '@/components/owner/pos/PosSaleDetailModal';

interface CartLine {
  key: string;
  product: PosProductOptionDTO;
  variantId: number | null;
  addonIds: number[];
  quantity: number;
  discountAmount: number;
}

interface CollectionDraft {
  key: string;
  paymentMethod: PosPaymentMethod;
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

export default function OwnerPosPage() {
  const toast = useToast();
  const [activeTab, setActiveTab] = useState<'new' | 'history'>('new');

  // New Sale state
  const [entryMode, setEntryMode] = useState<PosEntryMode>('QUICK_TOTAL');
  const [sourceChannel, setSourceChannel] = useState<PosSourceChannel>('WALK_IN');
  const [customerName, setCustomerName] = useState('');
  const [customerPhone, setCustomerPhone] = useState('');
  const [quickGross, setQuickGross] = useState('');
  const [quickDiscount, setQuickDiscount] = useState('0');
  const [cartLines, setCartLines] = useState<CartLine[]>([]);
  const [collections, setCollections] = useState<CollectionDraft[]>([
    { key: 'col-1', paymentMethod: 'CASH', amount: '', paymentReference: '' },
  ]);
  const [isSubmitting, setIsSubmitting] = useState(false);

  // Catalogue
  const [products, setProducts] = useState<PosProductOptionDTO[]>([]);
  const [productsLoading, setProductsLoading] = useState(true);
  const [productsError, setProductsError] = useState<string | null>(null);
  const [productSearch, setProductSearch] = useState('');

  // History state
  const [salesPage, setSalesPage] = useState<PosSalesPage | null>(null);
  const [salesLoading, setSalesLoading] = useState(false);
  const [salesError, setSalesError] = useState<string | null>(null);
  const [historyPage, setHistoryPage] = useState(0);
  const [historySearch, setHistorySearch] = useState('');
  const [historyChannel, setHistoryChannel] = useState('');
  const [historyStatus, setHistoryStatus] = useState('');
  const [historyFrom, setHistoryFrom] = useState('');
  const [historyTo, setHistoryTo] = useState('');

  // Detail modal
  const [selectedSaleId, setSelectedSaleId] = useState<number | null>(null);
  const [saleDetail, setSaleDetail] = useState<PosSaleDetailDTO | null>(null);
  const [detailLoading, setDetailLoading] = useState(false);
  const [detailError, setDetailError] = useState<string | null>(null);

  const historyReqId = useRef(0);

  const fetchProducts = useCallback(async () => {
    setProductsLoading(true);
    setProductsError(null);
    try {
      const data = await posApi.listProducts();
      setProducts(data);
    } catch (err) {
      setProductsError(getPosErrorMessage(err, 'Failed to load bakery products.'));
    } finally {
      setProductsLoading(false);
    }
  }, []);

  const fetchSalesHistory = useCallback(async () => {
    const reqId = ++historyReqId.current;
    setSalesLoading(true);
    setSalesError(null);
    try {
      const data = await posApi.listSales({
        page: historyPage,
        size: 10,
        channel: historyChannel || undefined,
        status: historyStatus || undefined,
        from: historyFrom ? `${historyFrom}T00:00:00Z` : undefined,
        to: historyTo ? `${historyTo}T23:59:59Z` : undefined,
        search: historySearch.trim() || undefined,
      });
      if (reqId === historyReqId.current) {
        setSalesPage(data);
      }
    } catch (err) {
      if (reqId === historyReqId.current) {
        setSalesError(getPosErrorMessage(err, 'Failed to load POS sales history.'));
      }
    } finally {
      if (reqId === historyReqId.current) {
        setSalesLoading(false);
      }
    }
  }, [historyPage, historyChannel, historyStatus, historyFrom, historyTo, historySearch]);

  useEffect(() => {
    fetchProducts();
  }, [fetchProducts]);

  useEffect(() => {
    if (activeTab === 'history') {
      fetchSalesHistory();
    }
  }, [activeTab, fetchSalesHistory]);

  const filteredProducts = useMemo(() => {
    const q = productSearch.trim().toLowerCase();
    if (!q) return products;
    return products.filter((p) => p.name.toLowerCase().includes(q));
  }, [products, productSearch]);

  const itemWisePreviewTotal = useMemo(() => {
    return cartLines.reduce((sum, line) => {
      const variant = line.product.variants.find((v) => v.id === line.variantId);
      const base = variant ? variant.price : line.product.price;
      const addonsSum = line.addonIds.reduce((aSum, aid) => {
        const addon = line.product.addons.find((a) => a.id === aid);
        return aSum + (addon ? addon.price : 0);
      }, 0);
      const lineGross = (base + addonsSum) * line.quantity;
      return sum + Math.max(0, lineGross - line.discountAmount);
    }, 0);
  }, [cartLines]);

  const previewSaleTotal = useMemo(() => {
    if (entryMode === 'QUICK_TOTAL') {
      const g = Number(quickGross) || 0;
      const d = Number(quickDiscount) || 0;
      return Math.max(0, g - d);
    }
    return itemWisePreviewTotal;
  }, [entryMode, quickGross, quickDiscount, itemWisePreviewTotal]);

  const totalCollectedDraft = useMemo(() => {
    return collections.reduce((sum, c) => sum + (Number(c.amount) || 0), 0);
  }, [collections]);

  const remainingDraft = Math.max(0, previewSaleTotal - totalCollectedDraft);

  const addProductToCart = (product: PosProductOptionDTO) => {
    const defaultVariant = product.variants.length > 0 ? product.variants[0].id : null;
    setCartLines((prev) => [
      ...prev,
      {
        key: `line-${product.id}-${Date.now()}-${Math.random().toString(36).slice(2, 6)}`,
        product,
        variantId: defaultVariant,
        addonIds: [],
        quantity: 1,
        discountAmount: 0,
      },
    ]);
  };

  const addCollectionRow = () => {
    setCollections((prev) => [
      ...prev,
      {
        key: `col-${Date.now()}-${prev.length}`,
        paymentMethod: 'UPI',
        amount: '',
        paymentReference: '',
      },
    ]);
  };

  const handleSubmitSale = async (e: React.FormEvent) => {
    e.preventDefault();
    if (isSubmitting) return;

    if (entryMode === 'QUICK_TOTAL' && (!Number(quickGross) || Number(quickGross) <= 0)) {
      toast.error('Enter a valid sale amount greater than zero.');
      return;
    }
    if (entryMode === 'ITEM_WISE' && cartLines.length === 0) {
      toast.error('Add at least one product for an Item-Wise sale.');
      return;
    }

    const validCollections = collections
      .filter((c) => Number(c.amount) > 0)
      .map((c, idx) => ({
        paymentMethod: c.paymentMethod,
        amount: Number(c.amount),
        paymentReference: c.paymentReference.trim() || undefined,
        idempotencyKey: `POS-COL-${Date.now()}-${idx}`,
      }));

    setIsSubmitting(true);
    try {
      const created = await posApi.createSale({
        sourceChannel,
        entryMode,
        customerName: customerName.trim() || undefined,
        customerPhone: customerPhone.trim() || undefined,
        grossAmount: entryMode === 'QUICK_TOTAL' ? Number(quickGross) : undefined,
        discountAmount: entryMode === 'QUICK_TOTAL' ? Number(quickDiscount) || 0 : 0,
        idempotencyKey: `POS-SALE-${Date.now()}`,
        items:
          entryMode === 'ITEM_WISE'
            ? cartLines.map((l) => ({
                productId: l.product.id,
                variantId: l.variantId,
                addonIds: l.addonIds,
                quantity: l.quantity,
                discountAmount: l.discountAmount,
              }))
            : [],
        collections: validCollections,
      });
      toast.success(`POS Sale #${created.sale.id} recorded (${formatInr(created.sale.netRevenue)}).`);
      setQuickGross('');
      setQuickDiscount('0');
      setCustomerName('');
      setCustomerPhone('');
      setCartLines([]);
      setCollections([{ key: 'col-1', paymentMethod: 'CASH', amount: '', paymentReference: '' }]);
    } catch (err) {
      toast.error(getPosErrorMessage(err, 'Failed to record POS sale.'));
    } finally {
      setIsSubmitting(false);
    }
  };

  const openSaleDetail = async (id: number) => {
    setSelectedSaleId(id);
    setSaleDetail(null);
    setDetailError(null);
    setDetailLoading(true);
    try {
      const data = await posApi.getSaleDetail(id);
      setSaleDetail(data);
    } catch (err) {
      setDetailError(getPosErrorMessage(err, 'Failed to load sale details.'));
    } finally {
      setDetailLoading(false);
    }
  };

  return (
    <div className="space-y-6">
      {/* Header */}
      <div className="flex flex-col sm:flex-row sm:items-center sm:justify-between gap-4">
        <div>
          <h1 className="text-2xl font-bold text-text-primary flex items-center gap-2">
            <Calculator className="w-6 h-6 text-brand-plum" />
            Manual POS
          </h1>
          <p className="text-sm text-text-secondary mt-1">
            Record walk-in, phone, and WhatsApp sales directly into your Unified Sales Ledger.
          </p>
        </div>
      </div>

      {/* Tabs */}
      <div className="border-b border-surface-border flex gap-6" role="tablist">
        <button
          type="button"
          role="tab"
          aria-selected={activeTab === 'new'}
          onClick={() => setActiveTab('new')}
          className={`pb-3 text-sm font-medium border-b-2 transition-colors ${
            activeTab === 'new'
              ? 'border-brand-plum text-brand-plum'
              : 'border-transparent text-text-secondary hover:text-text-primary'
          }`}
        >
          New Sale
        </button>
        <button
          type="button"
          role="tab"
          aria-selected={activeTab === 'history'}
          onClick={() => setActiveTab('history')}
          className={`pb-3 text-sm font-medium border-b-2 transition-colors ${
            activeTab === 'history'
              ? 'border-brand-plum text-brand-plum'
              : 'border-transparent text-text-secondary hover:text-text-primary'
          }`}
        >
          Recent Sales
        </button>
      </div>

      {activeTab === 'new' ? (
        <form onSubmit={handleSubmitSale} className="grid grid-cols-1 lg:grid-cols-12 gap-6">
          {/* Left Column: Mode & Entry */}
          <div className="lg:col-span-7 space-y-4">
            <Card className="p-4 space-y-4">
              <div className="flex flex-wrap items-center justify-between gap-3">
                <div className="flex gap-2" role="group" aria-label="Sale Mode">
                  <Button
                    type="button"
                    size="sm"
                    variant={entryMode === 'QUICK_TOTAL' ? 'primary' : 'secondary'}
                    onClick={() => setEntryMode('QUICK_TOTAL')}
                  >
                    Quick Total
                  </Button>
                  <Button
                    type="button"
                    size="sm"
                    variant={entryMode === 'ITEM_WISE' ? 'primary' : 'secondary'}
                    onClick={() => setEntryMode('ITEM_WISE')}
                  >
                    Item-Wise
                  </Button>
                </div>

                <select
                  aria-label="Source channel"
                  value={sourceChannel}
                  onChange={(e) => setSourceChannel(e.target.value as PosSourceChannel)}
                  className="px-3 py-1.5 text-sm border border-surface-border rounded-lg bg-white"
                >
                  <option value="WALK_IN">Walk-In</option>
                  <option value="PHONE">Phone Order</option>
                  <option value="WHATSAPP">WhatsApp</option>
                </select>
              </div>

              {/* Optional Walk-In Customer */}
              <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
                <input
                  type="text"
                  aria-label="Customer name (optional)"
                  placeholder="Customer name (optional)"
                  value={customerName}
                  onChange={(e) => setCustomerName(e.target.value)}
                  className="px-3 py-2 text-sm border border-surface-border rounded-lg bg-white"
                />
                <input
                  type="text"
                  aria-label="Customer phone (optional)"
                  placeholder="Customer phone (optional)"
                  value={customerPhone}
                  onChange={(e) => setCustomerPhone(e.target.value)}
                  className="px-3 py-2 text-sm border border-surface-border rounded-lg bg-white"
                />
              </div>

              {entryMode === 'QUICK_TOTAL' ? (
                <div className="grid grid-cols-1 sm:grid-cols-2 gap-3 pt-2">
                  <div>
                    <label htmlFor="quick-gross" className="block text-xs font-medium text-text-secondary mb-1">
                      Sale Amount (INR) *
                    </label>
                    <input
                      id="quick-gross"
                      type="number"
                      step="0.01"
                      min="0.01"
                      placeholder="e.g. 800"
                      value={quickGross}
                      onChange={(e) => setQuickGross(e.target.value)}
                      className="w-full px-3 py-2 text-sm border border-surface-border rounded-lg bg-white"
                    />
                  </div>
                  <div>
                    <label htmlFor="quick-discount" className="block text-xs font-medium text-text-secondary mb-1">
                      Discount (INR)
                    </label>
                    <input
                      id="quick-discount"
                      type="number"
                      step="0.01"
                      min="0"
                      value={quickDiscount}
                      onChange={(e) => setQuickDiscount(e.target.value)}
                      className="w-full px-3 py-2 text-sm border border-surface-border rounded-lg bg-white"
                    />
                  </div>
                </div>
              ) : (
                <div className="space-y-3 pt-2">
                  <div className="relative">
                    <Search className="w-4 h-4 text-text-secondary absolute left-3 top-1/2 -translate-y-1/2" />
                    <input
                      type="text"
                      aria-label="Search bakery products"
                      placeholder="Search bakery products..."
                      value={productSearch}
                      onChange={(e) => setProductSearch(e.target.value)}
                      className="w-full pl-9 pr-3 py-2 text-sm border border-surface-border rounded-lg bg-white"
                    />
                  </div>

                  {productsLoading ? (
                    <LoadingState message="Loading products..." />
                  ) : productsError ? (
                    <ErrorState message={productsError} onRetry={fetchProducts} />
                  ) : filteredProducts.length === 0 ? (
                    <EmptyState title="No products found" description="Add products in your bakery catalogue first." />
                  ) : (
                    <div className="grid grid-cols-1 sm:grid-cols-2 gap-2.5 max-h-72 overflow-y-auto pr-1">
                      {filteredProducts.map((p) => (
                        <div
                          key={p.id}
                          className="p-3 rounded-lg border border-surface-border bg-white flex items-center justify-between gap-2"
                        >
                          <div>
                            <p className="text-sm font-medium text-text-primary">{p.name}</p>
                            <p className="text-xs text-text-secondary">{formatInr(p.price)}</p>
                          </div>
                          <Button
                            type="button"
                            size="sm"
                            variant="secondary"
                            aria-label={`Add ${p.name}`}
                            onClick={() => addProductToCart(p)}
                          >
                            <Plus className="w-4 h-4" />
                          </Button>
                        </div>
                      ))}
                    </div>
                  )}
                </div>
              )}
            </Card>
          </div>

          {/* Right Column: Bill & Payment Collection */}
          <div className="lg:col-span-5 space-y-4">
            <Card className="p-4 space-y-4">
              <h2 className="text-base font-semibold text-text-primary flex items-center gap-2">
                <ShoppingBag className="w-4 h-4 text-brand-plum" />
                Bill &amp; Collection
              </h2>

              {entryMode === 'ITEM_WISE' && (
                <div className="space-y-2.5">
                  {cartLines.length === 0 ? (
                    <p className="text-xs text-text-secondary py-2">Select products from the left to build the bill.</p>
                  ) : (
                    cartLines.map((line) => (
                      <div key={line.key} className="p-2.5 rounded-lg border border-surface-border bg-surface-subtle space-y-2">
                        <div className="flex items-center justify-between gap-2">
                          <span className="text-sm font-medium">{line.product.name}</span>
                          <button
                            type="button"
                            aria-label={`Remove ${line.product.name}`}
                            onClick={() => setCartLines((prev) => prev.filter((l) => l.key !== line.key))}
                            className="text-rose-600 hover:text-rose-800"
                          >
                            <Trash2 className="w-4 h-4" />
                          </button>
                        </div>

                        <div className="grid grid-cols-2 gap-2 text-xs">
                          {line.product.variants.length > 0 && (
                            <select
                              aria-label={`Variant for ${line.product.name}`}
                              value={line.variantId ?? ''}
                              onChange={(e) =>
                                setCartLines((prev) =>
                                  prev.map((l) =>
                                    l.key === line.key ? { ...l, variantId: Number(e.target.value) || null } : l
                                  )
                                )
                              }
                              className="px-2 py-1 border border-surface-border rounded bg-white"
                            >
                              {line.product.variants.map((v) => (
                                <option key={v.id} value={v.id}>
                                  {v.name} ({formatInr(v.price)})
                                </option>
                              ))}
                            </select>
                          )}

                          <input
                            type="number"
                            min="1"
                            aria-label={`Quantity for ${line.product.name}`}
                            value={line.quantity}
                            onChange={(e) =>
                              setCartLines((prev) =>
                                prev.map((l) =>
                                  l.key === line.key ? { ...l, quantity: Math.max(1, Number(e.target.value) || 1) } : l
                                )
                              )
                            }
                            className="px-2 py-1 border border-surface-border rounded bg-white"
                          />
                        </div>

                        {line.product.addons.length > 0 && (
                          <div className="flex flex-wrap gap-2 pt-1">
                            {line.product.addons.map((addon) => {
                              const checked = line.addonIds.includes(addon.id);
                              return (
                                <label key={addon.id} className="inline-flex items-center gap-1 text-xs">
                                  <input
                                    type="checkbox"
                                    checked={checked}
                                    onChange={(e) =>
                                      setCartLines((prev) =>
                                        prev.map((l) =>
                                          l.key === line.key
                                            ? {
                                                ...l,
                                                addonIds: e.target.checked
                                                  ? [...l.addonIds, addon.id]
                                                  : l.addonIds.filter((id) => id !== addon.id),
                                              }
                                            : l
                                        )
                                      )
                                    }
                                  />
                                  {addon.name} (+{formatInr(addon.price)})
                                </label>
                              );
                            })}
                          </div>
                        )}
                      </div>
                    ))
                  )}
                </div>
              )}

              {/* Totals */}
              <div className="p-3 rounded-lg bg-brand-plum/5 border border-brand-plum/20 space-y-1 text-sm">
                <div className="flex justify-between">
                  <span className="text-text-secondary">Estimated Sale Total</span>
                  <span className="font-bold text-brand-plum">{formatInr(previewSaleTotal)}</span>
                </div>
                <div className="flex justify-between text-xs">
                  <span className="text-text-secondary">Amount Collected</span>
                  <span className="font-semibold text-emerald-700">{formatInr(totalCollectedDraft)}</span>
                </div>
                <div className="flex justify-between text-xs">
                  <span className="text-text-secondary">Remaining to Collect</span>
                  <span className="font-semibold text-amber-700">{formatInr(remainingDraft)}</span>
                </div>
              </div>

              {/* Split Payment Collections */}
              <div className="space-y-2">
                <div className="flex items-center justify-between">
                  <span className="text-xs font-semibold text-text-secondary uppercase tracking-wider">
                    Payment Collections
                  </span>
                  <Button type="button" size="sm" variant="ghost" onClick={addCollectionRow}>
                    + Split Payment
                  </Button>
                </div>

                {collections.map((c, idx) => (
                  <div key={c.key} className="grid grid-cols-12 gap-2 items-center">
                    <select
                      aria-label={`Payment method ${idx + 1}`}
                      value={c.paymentMethod}
                      onChange={(e) =>
                        setCollections((prev) =>
                          prev.map((row) =>
                            row.key === c.key ? { ...row, paymentMethod: e.target.value as PosPaymentMethod } : row
                          )
                        )
                      }
                      className="col-span-4 px-2 py-1.5 text-xs border border-surface-border rounded bg-white"
                    >
                      <option value="CASH">CASH</option>
                      <option value="UPI">UPI</option>
                      <option value="CARD">CARD</option>
                      <option value="OTHER">OTHER</option>
                    </select>
                    <input
                      type="number"
                      step="0.01"
                      min="0"
                      aria-label={`Collection amount ${idx + 1}`}
                      placeholder="Amount"
                      value={c.amount}
                      onChange={(e) =>
                        setCollections((prev) =>
                          prev.map((row) => (row.key === c.key ? { ...row, amount: e.target.value } : row))
                        )
                      }
                      className="col-span-3 px-2 py-1.5 text-xs border border-surface-border rounded bg-white"
                    />
                    <input
                      type="text"
                      aria-label={`Payment reference ${idx + 1}`}
                      placeholder="Ref (opt.)"
                      value={c.paymentReference}
                      onChange={(e) =>
                        setCollections((prev) =>
                          prev.map((row) => (row.key === c.key ? { ...row, paymentReference: e.target.value } : row))
                        )
                      }
                      className="col-span-4 px-2 py-1.5 text-xs border border-surface-border rounded bg-white"
                    />
                    {collections.length > 1 && (
                      <button
                        type="button"
                        aria-label={`Remove payment ${idx + 1}`}
                        onClick={() => setCollections((prev) => prev.filter((row) => row.key !== c.key))}
                        className="col-span-1 text-rose-600"
                      >
                        <Trash2 className="w-3.5 h-3.5" />
                      </button>
                    )}
                  </div>
                ))}

                <p className="text-[11px] text-text-secondary">
                  Personal UPI, Cash, and terminal Card payments are owner-confirmed direct bakery collections.
                </p>
              </div>

              <Button type="submit" variant="primary" className="w-full" disabled={isSubmitting}>
                {isSubmitting ? 'Recording Sale...' : 'Record POS Sale'}
              </Button>
            </Card>
          </div>
        </form>
      ) : (
        /* Recent Sales History */
        <div className="space-y-4">
          <Card className="p-4 grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-5 gap-3">
            <input
              type="text"
              aria-label="Search POS sales"
              placeholder="Search..."
              value={historySearch}
              onChange={(e) => {
                setHistorySearch(e.target.value);
                setHistoryPage(0);
              }}
              className="px-3 py-2 text-sm border border-surface-border rounded-lg bg-white"
            />
            <select
              aria-label="Filter history by channel"
              value={historyChannel}
              onChange={(e) => {
                setHistoryChannel(e.target.value);
                setHistoryPage(0);
              }}
              className="px-3 py-2 text-sm border border-surface-border rounded-lg bg-white"
            >
              <option value="">All Channels</option>
              <option value="WALK_IN">Walk-In</option>
              <option value="PHONE">Phone</option>
              <option value="WHATSAPP">WhatsApp</option>
            </select>
            <select
              aria-label="Filter history by status"
              value={historyStatus}
              onChange={(e) => {
                setHistoryStatus(e.target.value);
                setHistoryPage(0);
              }}
              className="px-3 py-2 text-sm border border-surface-border rounded-lg bg-white"
            >
              <option value="">All Statuses</option>
              <option value="RECORDED">RECORDED</option>
              <option value="VOIDED">VOIDED</option>
            </select>
            <input
              type="date"
              aria-label="History from date"
              value={historyFrom}
              onChange={(e) => {
                setHistoryFrom(e.target.value);
                setHistoryPage(0);
              }}
              className="px-3 py-2 text-sm border border-surface-border rounded-lg bg-white"
            />
            <input
              type="date"
              aria-label="History to date"
              value={historyTo}
              onChange={(e) => {
                setHistoryTo(e.target.value);
                setHistoryPage(0);
              }}
              className="px-3 py-2 text-sm border border-surface-border rounded-lg bg-white"
            />
          </Card>

          {salesLoading ? (
            <LoadingState message="Loading POS sales..." />
          ) : salesError ? (
            <ErrorState message={salesError} onRetry={fetchSalesHistory} />
          ) : !salesPage || salesPage.content.length === 0 ? (
            <EmptyState title="No POS sales found" description="Record a manual sale in the New Sale tab." />
          ) : (
            <>
              <div className="hidden md:block overflow-x-auto bg-white border border-surface-border rounded-xl">
                <table className="w-full text-left border-collapse text-sm">
                  <thead>
                    <tr className="border-b border-surface-border bg-surface-subtle text-xs font-semibold text-text-secondary">
                      <th className="py-3 px-4">ID</th>
                      <th className="py-3 px-4">Date</th>
                      <th className="py-3 px-4">Mode / Channel</th>
                      <th className="py-3 px-4">Customer</th>
                      <th className="py-3 px-4 text-right">Net Revenue</th>
                      <th className="py-3 px-4 text-right">Collected</th>
                      <th className="py-3 px-4">Status</th>
                      <th className="py-3 px-4 text-right">Action</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-surface-border">
                    {salesPage.content.map((s) => (
                      <tr key={s.id} className="hover:bg-surface-subtle/50">
                        <td className="py-3 px-4 font-medium">#{s.id}</td>
                        <td className="py-3 px-4 text-text-secondary">{formatDateShort(s.saleDate)}</td>
                        <td className="py-3 px-4 text-text-secondary">
                          {s.entryMode || 'POS'} · {s.sourceChannel}
                        </td>
                        <td className="py-3 px-4">{s.customerName || 'Walk-in'}</td>
                        <td className="py-3 px-4 text-right font-semibold text-brand-plum">
                          {formatInr(s.netRevenue)}
                        </td>
                        <td className="py-3 px-4 text-right">{formatInr(s.collectedAmount)}</td>
                        <td className="py-3 px-4">
                          <Badge variant={getStatusVariant(s.status)}>{s.status}</Badge>
                        </td>
                        <td className="py-3 px-4 text-right">
                          <Button
                            size="sm"
                            variant="ghost"
                            aria-label={`View POS sale ${s.id}`}
                            onClick={() => openSaleDetail(s.id)}
                          >
                            <Eye className="w-4 h-4" />
                          </Button>
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>

              <div className="md:hidden space-y-3" data-testid="pos-mobile-cards">
                {salesPage.content.map((s) => (
                  <Card key={s.id} className="p-4 space-y-2">
                    <div className="flex items-start justify-between">
                      <div>
                        <p className="font-semibold">Sale #{s.id}</p>
                        <p className="text-xs text-text-secondary">
                          {formatDateShort(s.saleDate)} · {s.sourceChannel}
                        </p>
                      </div>
                      <Badge variant={getStatusVariant(s.status)}>{s.status}</Badge>
                    </div>
                    <div className="flex justify-between text-xs">
                      <span>Net: {formatInr(s.netRevenue)}</span>
                      <span>Collected: {formatInr(s.collectedAmount)}</span>
                    </div>
                    <Button size="sm" variant="secondary" className="w-full" onClick={() => openSaleDetail(s.id)}>
                      View Details
                    </Button>
                  </Card>
                ))}
              </div>

              <div className="flex items-center justify-between pt-2">
                <p className="text-xs text-text-secondary">
                  Page {salesPage.number + 1} of {Math.max(1, salesPage.totalPages)}
                </p>
                <div className="flex items-center gap-2">
                  <Button
                    size="sm"
                    variant="secondary"
                    disabled={salesPage.first}
                    onClick={() => setHistoryPage((p) => Math.max(0, p - 1))}
                  >
                    <ChevronLeft className="w-4 h-4 mr-1" />
                    Previous
                  </Button>
                  <Button
                    size="sm"
                    variant="secondary"
                    disabled={salesPage.last}
                    onClick={() => setHistoryPage((p) => p + 1)}
                  >
                    Next
                    <ChevronRight className="w-4 h-4 ml-1" />
                  </Button>
                </div>
              </div>
            </>
          )}
        </div>
      )}

      <PosSaleDetailModal
        isOpen={selectedSaleId !== null}
        onClose={() => setSelectedSaleId(null)}
        detail={saleDetail}
        isLoading={detailLoading}
        error={detailError}
        onRetry={selectedSaleId !== null ? () => openSaleDetail(selectedSaleId) : undefined}
        onUpdated={(updated) => {
          setSaleDetail(updated);
          fetchSalesHistory();
        }}
      />
    </div>
  );
}
