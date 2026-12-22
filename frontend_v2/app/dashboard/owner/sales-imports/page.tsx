'use client';

import React, { useCallback, useEffect, useState } from 'react';
import {
  FileSpreadsheet,
  Download,
  Upload,
  CheckCircle2,
  AlertCircle,
  AlertTriangle,
  RefreshCw,
  RotateCcw,
  Eye,
  ChevronLeft,
  ChevronRight,
  History,
} from 'lucide-react';
import { Card } from '@/components/ui/Card';
import { Button } from '@/components/ui/Button';
import { Badge } from '@/components/ui/Badge';
import { LoadingState } from '@/components/ui/LoadingState';
import { EmptyState } from '@/components/ui/EmptyState';
import { ErrorState } from '@/components/ui/ErrorState';
import { useToast } from '@/components/common/Toast';
import { ExternalOrderChannel } from '@/types/externalOrders';
import {
  ConfirmImportResponse,
  ImportBatchDetailResponse,
  ImportBatchSummaryDTO,
  ImportPreviewResponse,
  ParsedRefundRowPayload,
  ParsedSaleRowPayload,
  SalesImportBatchStatus,
  SalesImportRowStatus,
  SalesImportType,
} from '@/types/externalSalesImport';
import { PageResponse } from '@/types/salesLedger';
import { ImportBatchDetailModal } from '@/components/owner/sales-imports/ImportBatchDetailModal';
import {
  externalSalesImportApi,
  getImportErrorMessage,
  MAX_CSV_FILE_SIZE_BYTES,
} from '@/lib/api/externalSalesImport';

const CHANNELS: ExternalOrderChannel[] = ['ZOMATO', 'SWIGGY', 'WHATSAPP', 'PHONE', 'WALK_IN', 'OTHER'];

function formatInr(amount: number | null | undefined): string {
  if (typeof amount !== 'number' || Number.isNaN(amount)) return '—';
  return new Intl.NumberFormat('en-IN', {
    style: 'currency',
    currency: 'INR',
    minimumFractionDigits: 2,
    maximumFractionDigits: 2,
  }).format(amount);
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

function getBatchBadgeVariant(status: SalesImportBatchStatus): 'success' | 'warning' | 'error' | 'default' {
  switch (status) {
    case 'COMPLETED':
      return 'success';
    case 'PARTIAL_SUCCESS':
    case 'PREVIEW':
    case 'CONFIRMING':
      return 'warning';
    case 'FAILED':
    case 'EXPIRED':
      return 'error';
    default:
      return 'default';
  }
}

function getRowBadgeVariant(status: SalesImportRowStatus): 'success' | 'warning' | 'error' | 'default' {
  switch (status) {
    case 'VALID':
    case 'IMPORTED':
      return 'success';
    case 'DUPLICATE_IN_FILE':
    case 'DUPLICATE_EXISTING':
    case 'SKIPPED':
      return 'warning';
    case 'INVALID':
    case 'FAILED':
      return 'error';
    default:
      return 'default';
  }
}

function makeBatchIdempotencyKey(batchId: number): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return `imp-${batchId}-${crypto.randomUUID()}`;
  }
  return `imp-${batchId}-${Date.now()}-${Math.random().toString(36).slice(2, 8)}`;
}

export default function OwnerSalesImportsPage() {
  const toast = useToast();

  const [importType, setImportType] = useState<SalesImportType>('SALES');
  const [sourceChannel, setSourceChannel] = useState<ExternalOrderChannel>('ZOMATO');
  const [selectedFile, setSelectedFile] = useState<File | null>(null);
  const [fileError, setFileError] = useState<string | null>(null);

  const [downloadingTemplate, setDownloadingTemplate] = useState(false);
  const [uploadingPreview, setUploadingPreview] = useState(false);
  const [previewError, setPreviewError] = useState<string | null>(null);
  const [preview, setPreview] = useState<ImportPreviewResponse | null>(null);

  const [confirmIdempotencyKey, setConfirmIdempotencyKey] = useState<string | null>(null);
  const [confirming, setConfirming] = useState(false);
  const [confirmError, setConfirmError] = useState<string | null>(null);
  const [confirmRetryable, setConfirmRetryable] = useState(false);
  const [confirmation, setConfirmation] = useState<ConfirmImportResponse | null>(null);

  // Import History state
  const [historyPage, setHistoryPage] = useState(0);
  const [historyTypeFilter, setHistoryTypeFilter] = useState<SalesImportType | ''>('');
  const [historyStatusFilter, setHistoryStatusFilter] = useState<SalesImportBatchStatus | ''>('');
  const [historyChannelFilter, setHistoryChannelFilter] = useState<ExternalOrderChannel | ''>('');
  const [historyFromDate, setHistoryFromDate] = useState('');
  const [historyToDate, setHistoryToDate] = useState('');
  const [historyData, setHistoryData] = useState<PageResponse<ImportBatchSummaryDTO> | null>(null);
  const [historyLoading, setHistoryLoading] = useState(true);
  const [historyError, setHistoryError] = useState<string | null>(null);

  // Batch Detail Modal state
  const [isDetailOpen, setIsDetailOpen] = useState(false);
  const [detailBatchId, setDetailBatchId] = useState<number | null>(null);
  const [detailData, setDetailData] = useState<ImportBatchDetailResponse | null>(null);
  const [detailLoading, setDetailLoading] = useState(false);
  const [detailError, setDetailError] = useState<string | null>(null);

  const fetchHistory = useCallback(async () => {
    setHistoryLoading(true);
    setHistoryError(null);
    try {
      const res = await externalSalesImportApi.listImportBatches({
        page: historyPage,
        size: 10,
        importType: historyTypeFilter,
        status: historyStatusFilter,
        channel: historyChannelFilter,
        from: historyFromDate ? `${historyFromDate}T00:00:00Z` : undefined,
        to: historyToDate ? `${historyToDate}T23:59:59Z` : undefined,
      });
      setHistoryData(res);
    } catch (err) {
      setHistoryError(getImportErrorMessage(err, 'Failed to load import history.'));
    } finally {
      setHistoryLoading(false);
    }
  }, [historyPage, historyTypeFilter, historyStatusFilter, historyChannelFilter, historyFromDate, historyToDate]);

  useEffect(() => {
    fetchHistory();
  }, [fetchHistory]);

  const openBatchDetail = async (batchId: number) => {
    setDetailBatchId(batchId);
    setIsDetailOpen(true);
    setDetailLoading(true);
    setDetailError(null);
    try {
      const res = await externalSalesImportApi.getImportBatchDetail(batchId);
      setDetailData(res);
    } catch (err) {
      setDetailError(getImportErrorMessage(err, 'Failed to load import batch details.'));
    } finally {
      setDetailLoading(false);
    }
  };

  const isRefundMode = importType === 'REFUNDS';

  const resetWorkflow = (nextType?: SalesImportType) => {
    if (nextType) setImportType(nextType);
    setSelectedFile(null);
    setFileError(null);
    setPreviewError(null);
    setPreview(null);
    setConfirmIdempotencyKey(null);
    setConfirmError(null);
    setConfirmRetryable(false);
    setConfirmation(null);
  };

  const handleDownloadTemplate = async (typeToDownload: SalesImportType) => {
    if (downloadingTemplate) return;
    setDownloadingTemplate(true);
    try {
      await externalSalesImportApi.downloadTemplate(typeToDownload);
      toast.success(
        typeToDownload === 'REFUNDS'
          ? 'External Refunds CSV template downloaded.'
          : 'External Sales CSV template downloaded.'
      );
    } catch (err) {
      toast.error(getImportErrorMessage(err, 'Failed to download CSV template.'));
    } finally {
      setDownloadingTemplate(false);
    }
  };

  const handleFileChange = (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0] || null;
    setFileError(null);
    setPreviewError(null);
    setPreview(null);
    setConfirmation(null);
    setConfirmError(null);
    setConfirmIdempotencyKey(null);

    if (!file) {
      setSelectedFile(null);
      return;
    }

    const lowerName = file.name.toLowerCase();
    const validExt = lowerName.endsWith('.csv');
    if (!validExt) {
      setSelectedFile(null);
      setFileError('Only .csv files are supported. Please upload a valid UTF-8 CSV file.');
      return;
    }
    if (file.size === 0) {
      setSelectedFile(null);
      setFileError('Uploaded CSV file is empty.');
      return;
    }
    if (file.size > MAX_CSV_FILE_SIZE_BYTES) {
      setSelectedFile(null);
      setFileError('CSV file exceeds maximum allowed size of 5 MB.');
      return;
    }

    setSelectedFile(file);
  };

  const handlePreviewUpload = async (e: React.FormEvent) => {
    e.preventDefault();
    if (uploadingPreview) return;

    if (!selectedFile) {
      setFileError('Please select a valid CSV file before generating a preview.');
      return;
    }

    setUploadingPreview(true);
    setPreviewError(null);
    setConfirmation(null);
    setConfirmError(null);
    setConfirmRetryable(false);

    try {
      const res = await externalSalesImportApi.previewImport(selectedFile, sourceChannel, importType);
      setPreview(res);
      setConfirmIdempotencyKey(makeBatchIdempotencyKey(res.batchId));
      toast.success(`Preview ready: ${res.previewValidRows} valid row(s) detected.`);
    } catch (err) {
      const msg = getImportErrorMessage(err, 'Failed to parse and preview CSV file.');
      setPreviewError(msg);
      toast.error(msg);
    } finally {
      setUploadingPreview(false);
    }
  };

  const canConfirm = Boolean(
    preview &&
      preview.status === 'PREVIEW' &&
      preview.previewValidRows > 0 &&
      !confirmation &&
      !confirming
  );

  const handleConfirmImport = async () => {
    if (!preview || confirming) return;
    setConfirming(true);
    setConfirmError(null);
    setConfirmRetryable(false);

    const key = confirmIdempotencyKey || makeBatchIdempotencyKey(preview.batchId);
    if (!confirmIdempotencyKey) {
      setConfirmIdempotencyKey(key);
    }

    try {
      const res = await externalSalesImportApi.confirmImport(preview.batchId, key);
      setConfirmation(res);
      toast.success(`Import batch #${res.batchId} finished with status ${res.status}.`);
      fetchHistory();
    } catch (err: any) {
      const status = err?.status;
      const msg = getImportErrorMessage(err, 'Import confirmation failed.');
      setConfirmError(msg);
      // 5xx or network error preserves VALID rows and allows retry with the SAME idempotencyKey
      setConfirmRetryable(typeof status !== 'number' || status >= 500);
      toast.error(msg);
    } finally {
      setConfirming(false);
    }
  };

  return (
    <div className="space-y-6 max-w-7xl">
      {/* Header */}
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-4 bg-white p-6 rounded-3xl border border-owner-border shadow-soft">
        <div className="space-y-1">
          <div className="inline-flex items-center gap-1.5 px-2.5 py-0.5 rounded-full bg-brand-blush text-brand-plum text-[11px] font-semibold">
            <FileSpreadsheet className="w-3.5 h-3.5" />
            <span>Batch CSV Reconciliation</span>
          </div>
          <h1 className="text-2xl font-bold font-serif text-owner-heading tracking-tight">
            External Sales &amp; Refund CSV Import
          </h1>
          <p className="text-xs text-owner-muted">
            Upload, preview, validate, and confirm external platform sales or refund CSV batches into your unified ledger
          </p>
        </div>

        <div className="inline-flex p-1 rounded-2xl bg-owner-canvas border border-owner-border self-start sm:self-auto">
          <button
            type="button"
            onClick={() => resetWorkflow('SALES')}
            className={`px-4 py-2 rounded-xl text-xs font-bold transition-all cursor-pointer ${
              !isRefundMode
                ? 'bg-brand-plum text-white shadow-soft'
                : 'text-owner-muted hover:text-owner-heading'
            }`}
          >
            External Sales Import
          </button>
          <button
            type="button"
            onClick={() => resetWorkflow('REFUNDS')}
            className={`px-4 py-2 rounded-xl text-xs font-bold transition-all cursor-pointer ${
              isRefundMode
                ? 'bg-amber-700 text-white shadow-soft'
                : 'text-owner-muted hover:text-owner-heading'
            }`}
          >
            External Refund Import
          </button>
        </div>
      </div>

      {/* Mode Banner */}
      {isRefundMode ? (
        <div className="p-4 rounded-2xl bg-amber-50 border border-amber-200 text-amber-900 text-xs flex items-start gap-2.5">
          <AlertTriangle className="w-4 h-4 text-amber-600 shrink-0 mt-0.5" />
          <div className="space-y-1">
            <p className="font-bold text-sm">External Refund Import Mode (Ledger Adjustment Only)</p>
            <p className="leading-relaxed">
              Refund rows record bakery-direct customer refunds (`BAKERY_DIRECT` / `OWNER`) against existing sales in the selected channel.
              The server enforces cumulative refundable caps (`min(customerPayable, netEligibleCollections) - priorRefunds`) and unique{' '}
              <span className="font-mono">external_refund_reference</span> values. Importing a refund CSV does not trigger automatic payment gateway payouts.
            </p>
          </div>
        </div>
      ) : (
        <div className="p-4 rounded-2xl bg-white border border-owner-border text-owner-muted text-xs flex items-start gap-2.5">
          <CheckCircle2 className="w-4 h-4 text-brand-plum shrink-0 mt-0.5" />
          <div className="space-y-1">
            <p className="font-semibold text-owner-heading">External Sales Import Mode</p>
            <p>
              Import historical or batch external sales from Zomato, Swiggy, WhatsApp, phone, or walk-in channels. Rows are validated and staged in preview before any ledger entries are committed.
            </p>
          </div>
        </div>
      )}

      {/* Template & Upload Section */}
      <div className="grid grid-cols-1 lg:grid-cols-3 gap-6">
        <Card className="p-6 space-y-4">
          <h2 className="font-serif font-bold text-lg text-owner-heading">1. CSV Template</h2>
          <p className="text-xs text-owner-muted leading-relaxed">
            {isRefundMode
              ? 'Required columns: external_reference, external_refund_reference, refund_amount, refunded_at, refund_payment_method, reason.'
              : 'Required columns: external_reference, sale_date, gross_amount. Optional: discount_amount, tax_amount, delivery_charge, platform_fee_amount, gateway_fee_amount, collection_source, payment_method, collected_amount.'}
          </p>
          <p className="text-[11px] text-owner-muted">
            Limits: UTF-8 CSV only, max <strong>5 MB</strong>, max <strong>2,000 data rows</strong>.
          </p>
          <div className="flex flex-col gap-2 pt-2">
            <Button
              type="button"
              variant="outline"
              size="sm"
              isLoading={downloadingTemplate}
              onClick={() => handleDownloadTemplate(importType)}
              className="gap-1.5 justify-center"
            >
              <Download className="w-3.5 h-3.5" />
              <span>
                {isRefundMode ? 'Download Refunds Template CSV' : 'Download Sales Template CSV'}
              </span>
            </Button>
          </div>
        </Card>

        <Card className="p-6 lg:col-span-2">
          <form onSubmit={handlePreviewUpload} className="space-y-4">
            <h2 className="font-serif font-bold text-lg text-owner-heading">2. Upload CSV for Preview</h2>
            <div className="grid grid-cols-1 sm:grid-cols-2 gap-4">
              <div>
                <label htmlFor="import-channel" className="block text-xs font-semibold text-owner-heading mb-1">
                  Source Channel
                </label>
                <select
                  id="import-channel"
                  value={sourceChannel}
                  onChange={(e) => {
                    setSourceChannel(e.target.value as ExternalOrderChannel);
                    setPreview(null);
                    setConfirmation(null);
                  }}
                  className="w-full px-3 py-2 rounded-xl border border-owner-border bg-white text-xs text-owner-heading"
                >
                  {CHANNELS.map((c) => (
                    <option key={c} value={c}>{c}</option>
                  ))}
                </select>
              </div>
              <div>
                <label htmlFor="csv-file-input" className="block text-xs font-semibold text-owner-heading mb-1">
                  CSV File (.csv, max 5 MB)
                </label>
                <input
                  id="csv-file-input"
                  type="file"
                  accept=".csv,text/csv"
                  onChange={handleFileChange}
                  className="w-full text-xs text-owner-heading file:mr-3 file:py-1.5 file:px-3 file:rounded-lg file:border file:border-owner-border file:text-xs file:font-semibold file:bg-owner-canvas file:text-owner-heading hover:file:bg-brand-cream cursor-pointer"
                />
              </div>
            </div>

            {selectedFile && (
              <p className="text-[11px] text-owner-muted">
                Selected: <strong className="text-owner-heading">{selectedFile.name}</strong> ({(selectedFile.size / 1024).toFixed(1)} KB)
              </p>
            )}

            {fileError && (
              <div role="alert" className="p-3 rounded-xl bg-rose-50 border border-rose-200 text-rose-800 text-xs flex items-center gap-2">
                <AlertCircle className="w-4 h-4 text-rose-600 shrink-0" />
                <span>{fileError}</span>
              </div>
            )}

            {previewError && (
              <div role="alert" className="p-3 rounded-xl bg-rose-50 border border-rose-200 text-rose-800 text-xs flex items-center gap-2">
                <AlertCircle className="w-4 h-4 text-rose-600 shrink-0" />
                <span>{previewError}</span>
              </div>
            )}

            <div className="flex flex-wrap items-center gap-3">
              <Button type="submit" isLoading={uploadingPreview} disabled={uploadingPreview} className="gap-1.5">
                <Upload className="w-3.5 h-3.5" />
                <span>{uploadingPreview ? 'Validating CSV...' : 'Upload & Preview'}</span>
              </Button>
              {(preview || confirmation) && (
                <Button type="button" variant="outline" size="sm" onClick={() => resetWorkflow()} className="gap-1">
                  <RotateCcw className="w-3.5 h-3.5" />
                  <span>Reset</span>
                </Button>
              )}
            </div>
          </form>
        </Card>
      </div>

      {uploadingPreview && (
        <Card className="p-8">
          <LoadingState message="Parsing and validating CSV rows..." />
        </Card>
      )}

      {/* Preview Results & Confirmation */}
      {preview && !confirmation && (
        <Card className="p-6 space-y-5">
          <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-4">
            <div className="space-y-1">
              <div className="flex flex-wrap items-center gap-2">
                <h2 className="font-serif font-bold text-lg text-owner-heading">
                  3. Preview Batch #{preview.batchId}
                </h2>
                <Badge variant={getBatchBadgeVariant(preview.status)} size="sm">{preview.status}</Badge>
                <Badge variant="default" size="sm">{preview.importType}</Badge>
                <Badge variant="default" size="sm">{preview.sourceChannel}</Badge>
              </div>
              <p className="text-xs text-owner-muted">
                File: <span className="font-mono">{preview.fileName}</span> • Preview expires:{' '}
                <strong>{formatDateTime(preview.expiresAt)}</strong>
              </p>
            </div>

            <Button
              type="button"
              size="lg"
              isLoading={confirming}
              disabled={!canConfirm}
              onClick={handleConfirmImport}
              className={isRefundMode ? 'bg-amber-700 hover:bg-amber-800 text-white' : ''}
            >
              {confirming
                ? 'Confirming Batch...'
                : isRefundMode
                ? `Confirm Refund Import (${preview.previewValidRows} Valid)`
                : `Confirm Sales Import (${preview.previewValidRows} Valid)`}
            </Button>
          </div>

          {/* Summary Counts */}
          <div className="grid grid-cols-2 sm:grid-cols-4 gap-3 text-xs">
            <div className="p-3 rounded-xl bg-owner-canvas border border-owner-border">
              <p className="text-owner-muted">Total Rows</p>
              <p className="text-lg font-bold text-owner-heading">{preview.totalRows}</p>
            </div>
            <div className="p-3 rounded-xl bg-emerald-50 border border-emerald-200">
              <p className="text-emerald-700">Valid Rows</p>
              <p className="text-lg font-bold text-emerald-900">{preview.previewValidRows}</p>
            </div>
            <div className="p-3 rounded-xl bg-amber-50 border border-amber-200">
              <p className="text-amber-700">Duplicate Rows</p>
              <p className="text-lg font-bold text-amber-900">{preview.previewDuplicateRows}</p>
            </div>
            <div className="p-3 rounded-xl bg-rose-50 border border-rose-200">
              <p className="text-rose-700">Invalid Rows</p>
              <p className="text-lg font-bold text-rose-900">{preview.previewInvalidRows}</p>
            </div>
          </div>

          {preview.previewValidRows === 0 && (
            <div className="p-3.5 rounded-xl bg-amber-50 border border-amber-200 text-amber-900 text-xs">
              No valid rows found to import. Fix invalid or duplicate rows in your CSV and upload a new preview.
            </div>
          )}

          {confirmError && (
            <div role="alert" className="p-4 rounded-xl bg-rose-50 border border-rose-200 text-rose-900 text-xs flex flex-col sm:flex-row sm:items-center justify-between gap-3">
              <div className="flex items-start gap-2">
                <AlertCircle className="w-4 h-4 text-rose-600 shrink-0 mt-0.5" />
                <div>
                  <p className="font-semibold">Confirmation Failed</p>
                  <p>{confirmError}</p>
                </div>
              </div>
              {confirmRetryable && (
                <Button type="button" size="sm" variant="outline" onClick={handleConfirmImport} className="gap-1 shrink-0 bg-white">
                  <RefreshCw className="w-3.5 h-3.5" />
                  Retry Confirmation
                </Button>
              )}
            </div>
          )}

          {/* Preview Row Table */}
          <div className="overflow-x-auto border border-owner-border rounded-xl">
            <table className="w-full text-left text-xs">
              <thead className="bg-owner-canvas text-owner-muted border-b border-owner-border uppercase tracking-wider font-semibold">
                <tr>
                  <th className="py-2.5 px-3">Row #</th>
                  <th className="py-2.5 px-3">External Ref</th>
                  {isRefundMode && <th className="py-2.5 px-3">Refund Ref</th>}
                  <th className="py-2.5 px-3">Status</th>
                  <th className="py-2.5 px-3 text-right">{isRefundMode ? 'Refund Amount' : 'Gross / Collected'}</th>
                  <th className="py-2.5 px-3">Validation Details</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-owner-border">
                {preview.rows.map((r) => {
                  const salePayload = !isRefundMode ? (r.parsedPayload as ParsedSaleRowPayload | null) : null;
                  const refundPayload = isRefundMode ? (r.parsedPayload as ParsedRefundRowPayload | null) : null;
                  return (
                    <tr key={r.rowNumber} className="hover:bg-owner-canvas/30">
                      <td className="py-2.5 px-3 font-mono">{r.rowNumber}</td>
                      <td className="py-2.5 px-3 font-mono font-medium text-owner-heading">
                        {r.externalReference || '—'}
                      </td>
                      {isRefundMode && (
                        <td className="py-2.5 px-3 font-mono text-owner-heading">
                          {refundPayload?.externalRefundReference || '—'}
                        </td>
                      )}
                      <td className="py-2.5 px-3">
                        <Badge variant={getRowBadgeVariant(r.validationStatus)} size="sm">
                          {r.validationStatus}
                        </Badge>
                      </td>
                      <td className="py-2.5 px-3 text-right font-semibold">
                        {isRefundMode
                          ? refundPayload
                            ? formatInr(refundPayload.refundAmount)
                            : '—'
                          : salePayload
                          ? `${formatInr(salePayload.grossAmount)} / ${formatInr(salePayload.collectedAmount)}`
                          : '—'}
                      </td>
                      <td className="py-2.5 px-3 text-rose-700">
                        {r.errorMessage || (r.validationStatus === 'VALID' ? 'Ready to import' : 'Skipped on confirm')}
                      </td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>
        </Card>
      )}

      {/* Confirmation Outcome */}
      {confirmation && (
        <Card className="p-6 space-y-5">
          <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-3">
            <div className="space-y-1">
              <div className="flex flex-wrap items-center gap-2">
                <h2 className="font-serif font-bold text-lg text-owner-heading">
                  Import Result — Batch #{confirmation.batchId}
                </h2>
                <Badge variant={getBatchBadgeVariant(confirmation.status)} size="sm">
                  {confirmation.status}
                </Badge>
                <Badge variant="default" size="sm">{confirmation.importType}</Badge>
              </div>
              <p className="text-xs text-owner-muted">
                Confirmed at: <strong>{formatDateTime(confirmation.confirmedAt)}</strong>
              </p>
            </div>
            <div className="flex flex-wrap gap-2">
              <Button type="button" size="sm" variant="outline" onClick={() => openBatchDetail(confirmation.batchId)}>
                Inspect Batch #{confirmation.batchId} in History
              </Button>
              <Button type="button" size="sm" variant="outline" onClick={() => resetWorkflow()}>
                Start New Import
              </Button>
            </div>
          </div>

          <div className="grid grid-cols-2 sm:grid-cols-4 gap-3 text-xs">
            <div className="p-3 rounded-xl bg-owner-canvas border border-owner-border">
              <p className="text-owner-muted">Total Rows</p>
              <p className="text-lg font-bold text-owner-heading">{confirmation.totalRows}</p>
            </div>
            <div className="p-3 rounded-xl bg-emerald-50 border border-emerald-200">
              <p className="text-emerald-700">Imported</p>
              <p className="text-lg font-bold text-emerald-900">{confirmation.importedRows}</p>
            </div>
            <div className="p-3 rounded-xl bg-amber-50 border border-amber-200">
              <p className="text-amber-700">Skipped / Duplicates</p>
              <p className="text-lg font-bold text-amber-900">{confirmation.skippedRows}</p>
            </div>
            <div className="p-3 rounded-xl bg-rose-50 border border-rose-200">
              <p className="text-rose-700">Failed</p>
              <p className="text-lg font-bold text-rose-900">{confirmation.failedRows}</p>
            </div>
          </div>

          <div className="overflow-x-auto border border-owner-border rounded-xl">
            <table className="w-full text-left text-xs">
              <thead className="bg-owner-canvas text-owner-muted border-b border-owner-border uppercase tracking-wider font-semibold">
                <tr>
                  <th className="py-2.5 px-3">Row #</th>
                  <th className="py-2.5 px-3">External Ref</th>
                  <th className="py-2.5 px-3">Outcome</th>
                  <th className="py-2.5 px-3">Ledger Record</th>
                  <th className="py-2.5 px-3">Details / Error</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-owner-border">
                {confirmation.rows.map((r) => (
                  <tr key={r.rowNumber} className="hover:bg-owner-canvas/30">
                    <td className="py-2.5 px-3 font-mono">{r.rowNumber}</td>
                    <td className="py-2.5 px-3 font-mono font-medium text-owner-heading">
                      {r.externalReference || '—'}
                    </td>
                    <td className="py-2.5 px-3">
                      <Badge variant={getRowBadgeVariant(r.validationStatus)} size="sm">
                        {r.validationStatus}
                      </Badge>
                    </td>
                    <td className="py-2.5 px-3 font-mono text-owner-muted">
                      {r.salesEntryId
                        ? `Sale #${r.salesEntryId}`
                        : r.adjustmentId
                        ? `Adjustment #${r.adjustmentId}`
                        : '—'}
                    </td>
                    <td className="py-2.5 px-3 text-rose-700">
                      {r.errorMessage || (r.validationStatus === 'IMPORTED' ? 'Committed to ledger' : '—')}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </Card>
      )}

      {/* Import History Section */}
      <div className="pt-4 space-y-4">
        <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-3">
          <div className="flex items-center gap-2.5">
            <div className="w-9 h-9 rounded-2xl bg-brand-blush text-brand-plum flex items-center justify-center shrink-0">
              <History className="w-4 h-4" />
            </div>
            <div>
              <h2 className="font-serif font-bold text-xl text-owner-heading">Import History</h2>
              <p className="text-xs text-owner-muted">
                Review past sales and refund import batches and inspect row-level outcomes
              </p>
            </div>
          </div>
          <Button type="button" size="sm" variant="outline" onClick={fetchHistory} className="gap-1.5 self-start sm:self-auto">
            <RefreshCw className="w-3.5 h-3.5" />
            <span>Refresh History</span>
          </Button>
        </div>

        {/* History Filters */}
        <Card className="p-4">
          <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-6 gap-3 items-end">
            <div>
              <label htmlFor="history-type" className="block text-[11px] font-semibold text-owner-muted mb-1">
                Import Type
              </label>
              <select
                id="history-type"
                value={historyTypeFilter}
                onChange={(e) => {
                  setHistoryTypeFilter(e.target.value as SalesImportType | '');
                  setHistoryPage(0);
                }}
                className="w-full px-3 py-2 rounded-xl border border-owner-border bg-white text-xs text-owner-heading"
              >
                <option value="">All Types</option>
                <option value="SALES">SALES</option>
                <option value="REFUNDS">REFUNDS</option>
              </select>
            </div>
            <div>
              <label htmlFor="history-status" className="block text-[11px] font-semibold text-owner-muted mb-1">
                Batch Status
              </label>
              <select
                id="history-status"
                value={historyStatusFilter}
                onChange={(e) => {
                  setHistoryStatusFilter(e.target.value as SalesImportBatchStatus | '');
                  setHistoryPage(0);
                }}
                className="w-full px-3 py-2 rounded-xl border border-owner-border bg-white text-xs text-owner-heading"
              >
                <option value="">All Statuses</option>
                <option value="PREVIEW">PREVIEW</option>
                <option value="CONFIRMING">CONFIRMING</option>
                <option value="COMPLETED">COMPLETED</option>
                <option value="PARTIAL_SUCCESS">PARTIAL_SUCCESS</option>
                <option value="FAILED">FAILED</option>
                <option value="EXPIRED">EXPIRED</option>
              </select>
            </div>
            <div>
              <label htmlFor="history-channel" className="block text-[11px] font-semibold text-owner-muted mb-1">
                Channel
              </label>
              <select
                id="history-channel"
                value={historyChannelFilter}
                onChange={(e) => {
                  setHistoryChannelFilter(e.target.value as ExternalOrderChannel | '');
                  setHistoryPage(0);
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
              <label htmlFor="history-from" className="block text-[11px] font-semibold text-owner-muted mb-1">
                From Date
              </label>
              <input
                id="history-from"
                type="date"
                value={historyFromDate}
                onChange={(e) => {
                  setHistoryFromDate(e.target.value);
                  setHistoryPage(0);
                }}
                className="w-full px-3 py-2 rounded-xl border border-owner-border bg-white text-xs text-owner-heading"
              />
            </div>
            <div>
              <label htmlFor="history-to" className="block text-[11px] font-semibold text-owner-muted mb-1">
                To Date
              </label>
              <input
                id="history-to"
                type="date"
                value={historyToDate}
                onChange={(e) => {
                  setHistoryToDate(e.target.value);
                  setHistoryPage(0);
                }}
                className="w-full px-3 py-2 rounded-xl border border-owner-border bg-white text-xs text-owner-heading"
              />
            </div>
            <div>
              <Button
                type="button"
                size="sm"
                variant="outline"
                onClick={() => {
                  setHistoryTypeFilter('');
                  setHistoryStatusFilter('');
                  setHistoryChannelFilter('');
                  setHistoryFromDate('');
                  setHistoryToDate('');
                  setHistoryPage(0);
                }}
              >
                Reset Filters
              </Button>
            </div>
          </div>
        </Card>

        {/* History Table */}
        <Card className="overflow-hidden">
          {historyLoading ? (
            <div className="py-10">
              <LoadingState message="Loading import history..." />
            </div>
          ) : historyError ? (
            <div className="p-6">
              <ErrorState title="Failed to load import history" message={historyError} onRetry={fetchHistory} />
            </div>
          ) : !historyData || historyData.content.length === 0 ? (
            <div className="p-10">
              <EmptyState
                title="No import batches found"
                description="Upload a sales or refund CSV above to create your first import batch."
              />
            </div>
          ) : (
            <>
              <div className="overflow-x-auto">
                <table className="w-full text-left text-xs">
                  <thead>
                    <tr className="border-b border-owner-border bg-owner-canvas/50 text-owner-muted uppercase tracking-wider font-semibold">
                      <th className="py-3 px-4">Batch</th>
                      <th className="py-3 px-4">Type / Channel</th>
                      <th className="py-3 px-4">Status</th>
                      <th className="py-3 px-4">Rows (Imp / Skip / Fail)</th>
                      <th className="py-3 px-4">Created / Confirmed</th>
                      <th className="py-3 px-4 text-right">Action</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-owner-border">
                    {historyData.content.map((b) => (
                      <tr key={b.batchId} className="hover:bg-owner-canvas/30">
                        <td className="py-3 px-4">
                          <div className="font-semibold text-owner-heading">#{b.batchId}</div>
                          <div className="text-[11px] font-mono text-owner-muted">{b.fileName}</div>
                        </td>
                        <td className="py-3 px-4">
                          <div className="flex flex-wrap gap-1">
                            <Badge variant={b.importType === 'REFUNDS' ? 'warning' : 'default'} size="sm">
                              {b.importType}
                            </Badge>
                            <Badge variant="default" size="sm">{b.sourceChannel}</Badge>
                          </div>
                        </td>
                        <td className="py-3 px-4">
                          <Badge variant={getBatchBadgeVariant(b.status)} size="sm">{b.status}</Badge>
                        </td>
                        <td className="py-3 px-4 font-mono">
                          <span className="text-emerald-700 font-semibold">{b.importedRows}</span> /{' '}
                          <span className="text-amber-700">{b.skippedRows}</span> /{' '}
                          <span className="text-rose-700">{b.failedRows}</span>{' '}
                          <span className="text-owner-muted">(of {b.totalRows})</span>
                        </td>
                        <td className="py-3 px-4 text-[11px] text-owner-muted">
                          <div>{formatDateTime(b.createdAt)}</div>
                          {b.confirmedAt && <div>Conf: {formatDateTime(b.confirmedAt)}</div>}
                        </td>
                        <td className="py-3 px-4 text-right">
                          <Button
                            type="button"
                            size="sm"
                            variant="outline"
                            onClick={() => openBatchDetail(b.batchId)}
                            className="gap-1"
                          >
                            <Eye className="w-3.5 h-3.5" />
                            <span>View</span>
                          </Button>
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>

              <div className="flex items-center justify-between px-4 py-3 border-t border-owner-border bg-owner-canvas/30 text-xs">
                <span className="text-owner-muted">
                  Page <strong>{historyData.number + 1}</strong> of <strong>{Math.max(historyData.totalPages, 1)}</strong>{' '}
                  ({historyData.totalElements} batches)
                </span>
                <div className="flex gap-1.5">
                  <Button
                    type="button"
                    size="sm"
                    variant="outline"
                    disabled={historyData.first}
                    onClick={() => setHistoryPage((p) => Math.max(0, p - 1))}
                  >
                    <ChevronLeft className="w-3.5 h-3.5" /> Prev
                  </Button>
                  <Button
                    type="button"
                    size="sm"
                    variant="outline"
                    disabled={historyData.last}
                    onClick={() => setHistoryPage((p) => p + 1)}
                  >
                    Next <ChevronRight className="w-3.5 h-3.5" />
                  </Button>
                </div>
              </div>
            </>
          )}
        </Card>
      </div>

      <ImportBatchDetailModal
        isOpen={isDetailOpen}
        onClose={() => setIsDetailOpen(false)}
        detail={detailData}
        loading={detailLoading}
        error={detailError}
        onRetry={detailBatchId ? () => openBatchDetail(detailBatchId) : undefined}
      />
    </div>
  );
}
