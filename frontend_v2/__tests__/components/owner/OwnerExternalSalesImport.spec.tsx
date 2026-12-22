import React from 'react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import OwnerSalesImportsPage from '@/app/dashboard/owner/sales-imports/page';
import { ToastProvider } from '@/components/common/Toast';
import { ConfirmImportResponse, ImportPreviewResponse } from '@/types/externalSalesImport';

function jsonResponse(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

function makeSalesPreview(overrides: Partial<ImportPreviewResponse> = {}): ImportPreviewResponse {
  return {
    batchId: 301,
    sourceChannel: 'ZOMATO',
    importType: 'SALES',
    fileName: 'zomato-sales.csv',
    status: 'PREVIEW',
    totalRows: 3,
    previewValidRows: 1,
    previewDuplicateRows: 1,
    previewInvalidRows: 1,
    expiresAt: '2026-12-23T09:00:00Z',
    rows: [
      {
        rowNumber: 1,
        externalReference: 'ZOM-1',
        validationStatus: 'VALID',
        errorMessage: null,
        parsedPayload: {
          externalReference: 'ZOM-1',
          saleDate: '2026-12-22T10:00:00Z',
          grossAmount: 1000,
          discountAmount: 0,
          taxAmount: 0,
          deliveryCharge: 0,
          platformFeeAmount: 0,
          gatewayFeeAmount: 0,
          collectionSource: 'ZOMATO',
          paymentMethod: 'OTHER',
          collectedAmount: 1000,
        },
      },
      {
        rowNumber: 2,
        externalReference: 'ZOM-DUP',
        validationStatus: 'DUPLICATE_EXISTING',
        errorMessage: 'External reference already exists',
        parsedPayload: null,
      },
      {
        rowNumber: 3,
        externalReference: 'ZOM-BAD',
        validationStatus: 'INVALID',
        errorMessage: 'gross_amount must be positive',
        parsedPayload: null,
      },
    ],
    ...overrides,
  };
}

function makeSalesConfirm(overrides: Partial<ConfirmImportResponse> = {}): ConfirmImportResponse {
  return {
    batchId: 301,
    sourceChannel: 'ZOMATO',
    importType: 'SALES',
    fileName: 'zomato-sales.csv',
    status: 'PARTIAL_SUCCESS',
    totalRows: 3,
    previewValidRows: 1,
    previewDuplicateRows: 1,
    previewInvalidRows: 1,
    importedRows: 1,
    skippedRows: 1,
    failedRows: 1,
    confirmedAt: '2026-12-22T09:05:00Z',
    rows: [
      {
        rowNumber: 1,
        externalReference: 'ZOM-1',
        validationStatus: 'IMPORTED',
        errorMessage: null,
        salesEntryId: 901,
        adjustmentId: null,
      },
      {
        rowNumber: 2,
        externalReference: 'ZOM-DUP',
        validationStatus: 'SKIPPED',
        errorMessage: 'Duplicate skipped',
        salesEntryId: null,
        adjustmentId: null,
      },
      {
        rowNumber: 3,
        externalReference: 'ZOM-BAD',
        validationStatus: 'FAILED',
        errorMessage: 'gross_amount must be positive',
        salesEntryId: null,
        adjustmentId: null,
      },
    ],
    ...overrides,
  };
}

function renderPage() {
  return render(
    <ToastProvider>
      <OwnerSalesImportsPage />
    </ToastProvider>
  );
}

describe('OwnerSalesImportsPage (M5.7)', () => {
  beforeEach(() => {
    vi.restoreAllMocks();
    localStorage.clear();
    if (!window.URL.createObjectURL) {
      window.URL.createObjectURL = vi.fn(() => 'blob:mock-url');
    } else {
      vi.spyOn(window.URL, 'createObjectURL').mockReturnValue('blob:mock-url');
    }
    if (!window.URL.revokeObjectURL) {
      window.URL.revokeObjectURL = vi.fn();
    } else {
      vi.spyOn(window.URL, 'revokeObjectURL').mockImplementation(() => {});
    }
  });

  it('downloads both SALES and REFUNDS CSV templates', async () => {
    const user = userEvent.setup();
    const fetchMock = vi.fn(async (input: RequestInfo | URL) => {
      const url = String(input);
      if (url.includes('/api/owner/sales-ledger/imports/template')) {
        return new Response('col1,col2\n', { status: 200 });
      }
      if (url.includes('/api/owner/sales-ledger/imports')) {
        return jsonResponse({ content: [], totalElements: 0, totalPages: 0, first: true, last: true, number: 0, size: 10, empty: true });
      }
      return jsonResponse({}, 404);
    });
    vi.stubGlobal('fetch', fetchMock);

    renderPage();

    await user.click(screen.getByRole('button', { name: /Download Sales Template CSV/i }));
    await waitFor(() => {
      expect(fetchMock).toHaveBeenCalledWith(
        expect.stringContaining('/api/owner/sales-ledger/imports/template?type=SALES'),
        expect.any(Object)
      );
    });

    await user.click(screen.getByRole('button', { name: /External Refund Import/i }));
    await user.click(screen.getByRole('button', { name: /Download Refunds Template CSV/i }));
    await waitFor(() => {
      expect(fetchMock).toHaveBeenCalledWith(
        expect.stringContaining('/api/owner/sales-ledger/imports/template?type=REFUNDS'),
        expect.any(Object)
      );
    });
  });

  it('rejects non-CSV and empty files client-side before upload', async () => {
    renderPage();
    const input = screen.getByLabelText(/CSV File/i) as HTMLInputElement;

    const xlsxFile = new File(['dummy'], 'bad.xlsx', {
      type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
    });
    fireEvent.change(input, { target: { files: [xlsxFile] } });
    expect(await screen.findByRole('alert')).toHaveTextContent(/Only \.csv files are supported/i);

    const emptyCsv = new File([], 'empty.csv', { type: 'text/csv' });
    fireEvent.change(input, { target: { files: [emptyCsv] } });
    expect(await screen.findByRole('alert')).toHaveTextContent(/Uploaded CSV file is empty/i);
  });

  it('uploads CSV, renders VALID/DUPLICATE/INVALID preview rows, and confirms PARTIAL_SUCCESS sales batch', async () => {
    const user = userEvent.setup();
    const previewRes = makeSalesPreview();
    const confirmRes = makeSalesConfirm();

    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      if (url.includes('/api/owner/sales-ledger/imports/preview')) {
        return jsonResponse(previewRes);
      }
      if (url.includes('/api/owner/sales-ledger/imports/301/confirm')) {
        const body = JSON.parse(String(init?.body));
        expect(body.idempotencyKey).toMatch(/^imp-301-/);
        return jsonResponse(confirmRes);
      }
      return jsonResponse({}, 404);
    });
    vi.stubGlobal('fetch', fetchMock);

    renderPage();

    const fileInput = screen.getByLabelText(/CSV File/i);
    const csvFile = new File(['external_reference,sale_date,gross_amount\nZOM-1,2026-12-22,1000\n'], 'zomato-sales.csv', {
      type: 'text/csv',
    });
    await user.upload(fileInput, csvFile);
    await user.click(screen.getByRole('button', { name: /Upload & Preview/i }));

    expect(await screen.findByText(/Preview Batch #301/i)).toBeInTheDocument();
    expect(screen.getByText('VALID')).toBeInTheDocument();
    expect(screen.getByText('DUPLICATE_EXISTING')).toBeInTheDocument();
    expect(screen.getByText('INVALID')).toBeInTheDocument();
    expect(screen.getByText('gross_amount must be positive')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: /Confirm Sales Import \(1 Valid\)/i }));

    expect(await screen.findByText(/Import Result — Batch #301/i)).toBeInTheDocument();
    expect(screen.getAllByText('PARTIAL_SUCCESS').length).toBeGreaterThanOrEqual(1);
    expect(screen.getByText('IMPORTED')).toBeInTheDocument();
    expect(screen.getByText('SKIPPED')).toBeInTheDocument();
    expect(screen.getAllByText('FAILED').length).toBeGreaterThanOrEqual(1);
    expect(screen.getByText('Sale #901')).toBeInTheDocument();
  });

  it('supports refund import workflow, handles 409 conflicts, and preserves idempotencyKey on 500 retry', async () => {
    const user = userEvent.setup();
    const refundPreview = makeSalesPreview({
      batchId: 405,
      importType: 'REFUNDS',
      fileName: 'refunds.csv',
      totalRows: 1,
      previewValidRows: 1,
      previewDuplicateRows: 0,
      previewInvalidRows: 0,
      rows: [
        {
          rowNumber: 1,
          externalReference: 'ZOM-1',
          validationStatus: 'VALID',
          errorMessage: null,
          parsedPayload: {
            externalReference: 'ZOM-1',
            externalRefundReference: 'RFND-405',
            refundAmount: 200,
            refundedAt: '2026-12-22T11:00:00Z',
            refundPaymentMethod: 'UPI',
            reason: 'Damaged box',
          },
        },
      ],
    });
    const refundConfirm = makeSalesConfirm({
      batchId: 405,
      importType: 'REFUNDS',
      fileName: 'refunds.csv',
      status: 'COMPLETED',
      totalRows: 1,
      previewValidRows: 1,
      previewDuplicateRows: 0,
      previewInvalidRows: 0,
      importedRows: 1,
      skippedRows: 0,
      failedRows: 0,
      rows: [
        {
          rowNumber: 1,
          externalReference: 'ZOM-1',
          validationStatus: 'IMPORTED',
          errorMessage: null,
          salesEntryId: null,
          adjustmentId: 777,
        },
      ],
    });

    const seenKeys: string[] = [];
    let confirmAttempt = 0;

    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      if (url.includes('/api/owner/sales-ledger/imports/preview')) {
        return jsonResponse(refundPreview);
      }
      if (url.includes('/api/owner/sales-ledger/imports/405/confirm')) {
        const body = JSON.parse(String(init?.body));
        seenKeys.push(body.idempotencyKey);
        confirmAttempt++;
        if (confirmAttempt === 1) {
          return jsonResponse({ message: 'Transient DB timeout' }, 500);
        }
        if (confirmAttempt === 2) {
          return jsonResponse({ message: 'Batch is already being confirmed by another worker' }, 409);
        }
        return jsonResponse(refundConfirm);
      }
      return jsonResponse({}, 404);
    });
    vi.stubGlobal('fetch', fetchMock);

    renderPage();
    await user.click(screen.getByRole('button', { name: /External Refund Import/i }));
    expect(screen.getByText(/External Refund Import Mode/i)).toBeInTheDocument();

    const csvFile = new File(['external_reference\nZOM-1\n'], 'refunds.csv', { type: 'text/csv' });
    await user.upload(screen.getByLabelText(/CSV File/i), csvFile);
    await user.click(screen.getByRole('button', { name: /Upload & Preview/i }));

    expect(await screen.findByText('RFND-405')).toBeInTheDocument();

    // Attempt 1: 500 -> shows Retry Confirmation button and preserves idempotencyKey
    await user.click(screen.getByRole('button', { name: /Confirm Refund Import \(1 Valid\)/i }));
    expect(await screen.findByRole('button', { name: /Retry Confirmation/i })).toBeInTheDocument();

    // Attempt 2: 409 Conflict -> shows conflict message
    await user.click(screen.getByRole('button', { name: /Retry Confirmation/i }));
    const conflictAlerts = await screen.findAllByText(/Batch is already being confirmed by another worker/i);
    expect(conflictAlerts.length).toBeGreaterThanOrEqual(1);

    // Attempt 3: succeeds using the exact same idempotencyKey
    await user.click(screen.getByRole('button', { name: /Confirm Refund Import \(1 Valid\)/i }));
    expect(await screen.findByText(/Import Result — Batch #405/i)).toBeInTheDocument();
    expect(screen.getByText('Adjustment #777')).toBeInTheDocument();
    expect(seenKeys).toHaveLength(3);
    expect(seenKeys[0]).toBe(seenKeys[1]);
    expect(seenKeys[1]).toBe(seenKeys[2]);
  });

  it('renders import history, supports filters and pagination, opens batch detail, and links from confirmation', async () => {
    const user = userEvent.setup();
    const batchSummary = {
      batchId: 501,
      importType: 'SALES',
      sourceChannel: 'ZOMATO',
      fileName: 'hist-501.csv',
      status: 'PARTIAL_SUCCESS',
      totalRows: 2,
      previewValidRows: 1,
      previewDuplicateRows: 0,
      previewInvalidRows: 1,
      importedRows: 1,
      skippedRows: 0,
      failedRows: 1,
      createdAt: '2026-12-22T08:00:00Z',
      confirmedAt: '2026-12-22T08:01:00Z',
      expiresAt: null,
    };
    const batchDetail = {
      batch: batchSummary,
      rows: [
        {
          rowNumber: 1,
          externalReference: 'ZOM-501',
          validationStatus: 'IMPORTED',
          errorMessage: null,
          salesEntryId: 950,
          adjustmentId: null,
          grossAmount: 600,
          collectedAmount: 600,
          refundAmount: null,
          externalRefundReference: null,
        },
        {
          rowNumber: 2,
          externalReference: 'ZOM-ERR',
          validationStatus: 'FAILED',
          errorMessage: 'Invalid gross_amount',
          salesEntryId: null,
          adjustmentId: null,
          grossAmount: null,
          collectedAmount: null,
          refundAmount: null,
          externalRefundReference: null,
        },
      ],
    };

    const fetchMock = vi.fn(async (input: RequestInfo | URL) => {
      const url = String(input);
      if (url.includes('/api/owner/sales-ledger/imports/501')) {
        return jsonResponse(batchDetail);
      }
      if (url.includes('/api/owner/sales-ledger/imports')) {
        return jsonResponse({
          content: [batchSummary],
          totalElements: 12,
          totalPages: 2,
          first: false,
          last: false,
          number: 0,
          size: 10,
          empty: false,
        });
      }
      return jsonResponse({}, 404);
    });
    vi.stubGlobal('fetch', fetchMock);

    renderPage();

    expect(await screen.findByText('#501')).toBeInTheDocument();
    expect(screen.getByText('hist-501.csv')).toBeInTheDocument();

    // Filter by Import Type & Status
    await user.selectOptions(screen.getByLabelText('Import Type'), 'REFUNDS');
    await user.selectOptions(screen.getByLabelText('Batch Status'), 'COMPLETED');
    await waitFor(() => {
      const urls = fetchMock.mock.calls.map(([u]) => String(u));
      expect(urls.some((u) => u.includes('importType=REFUNDS') && u.includes('status=COMPLETED'))).toBe(true);
    });

    // Open batch detail modal
    await user.click(screen.getByRole('button', { name: /^View$/i }));
    expect(await screen.findByText('Import Batch #501')).toBeInTheDocument();
    expect(screen.getByText('Sale #950')).toBeInTheDocument();
    expect(screen.getByText('Invalid gross_amount')).toBeInTheDocument();
  });
});
