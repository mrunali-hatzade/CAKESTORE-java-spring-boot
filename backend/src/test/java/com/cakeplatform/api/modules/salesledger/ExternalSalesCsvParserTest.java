package com.cakeplatform.api.modules.salesledger;

import com.cakeplatform.api.modules.salesledger.ExternalSalesCsvParser.ParsedRowResult;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExternalSalesCsvParserTest {

    private final ExternalSalesCsvParser parser = new ExternalSalesCsvParser();
    private final ZoneId ist = ZoneId.of("Asia/Kolkata");
    private final Instant now = Instant.parse("2026-12-20T12:00:00Z");

    @Test
    void parsesValidSalesCsvAndPreservesNullableTax() {
        String csv = """
                external_reference,sale_date,gross_amount,discount_amount,tax_amount,delivery_charge,platform_fee_amount,gateway_fee_amount
                ZOM-101,2026-12-15T14:30:00,1000.00,50.00,,40.00,0.00,12.50
                ZOM-102,2026-12-16,500.00,,,,,
                """;
        List<ParsedRowResult> rows = parser.parse(csv.getBytes(StandardCharsets.UTF_8), SalesImportType.SALES, "ZOMATO", ist, now);
        assertThat(rows).hasSize(2);
        assertThat(rows.get(0).status()).isEqualTo(SalesImportRowStatus.VALID);
        assertThat(rows.get(0).salePayload().taxAmount()).isNull();
        assertThat(rows.get(0).salePayload().grossAmount()).isEqualByComparingTo(new BigDecimal("1000.00"));
        assertThat(rows.get(0).salePayload().collectionSource()).isEqualTo("ZOMATO");
        assertThat(rows.get(1).status()).isEqualTo(SalesImportRowStatus.VALID);
        assertThat(rows.get(1).salePayload().discountAmount()).isEqualByComparingTo(BigDecimal.ZERO);
    }

    @Test
    void parsesValidRefundsCsv() {
        String csv = """
                external_reference,external_refund_reference,refund_amount,refunded_at,refund_payment_method,reason
                ZOM-101,RFND-1,200.00,2026-12-18T10:00:00,UPI,Damaged cake box
                """;
        List<ParsedRowResult> rows = parser.parse(csv.getBytes(StandardCharsets.UTF_8), SalesImportType.REFUNDS, "ZOMATO", ist, now);
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).status()).isEqualTo(SalesImportRowStatus.VALID);
        assertThat(rows.get(0).refundPayload().refundPaymentMethod()).isEqualTo("UPI");
        assertThat(rows.get(0).refundPayload().refundAmount()).isEqualByComparingTo(new BigDecimal("200.00"));
    }

    @Test
    void rejectsMissingDuplicateUnexpectedHeadersAndMalformedQuoting() {
        String missingHeader = "external_reference,sale_date\nZOM-1,2026-12-15\n";
        assertThatThrownBy(() -> parser.parse(missingHeader.getBytes(StandardCharsets.UTF_8), SalesImportType.SALES, "ZOMATO", ist, now))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Missing required CSV header");

        String dupHeader = "external_reference,sale_date,gross_amount,gross_amount\nZOM-1,2026-12-15,100,100\n";
        assertThatThrownBy(() -> parser.parse(dupHeader.getBytes(StandardCharsets.UTF_8), SalesImportType.SALES, "ZOMATO", ist, now))
                .isInstanceOf(IllegalArgumentException.class);

        String unexpectedHeader = "external_reference,sale_date,gross_amount,customer_phone\nZOM-1,2026-12-15,100,9999999999\n";
        assertThatThrownBy(() -> parser.parse(unexpectedHeader.getBytes(StandardCharsets.UTF_8), SalesImportType.SALES, "ZOMATO", ist, now))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Unexpected CSV header");

        String badQuote = "external_reference,sale_date,gross_amount\n\"ZOM-1,2026-12-15,100.00\n";
        assertThatThrownBy(() -> parser.parse(badQuote.getBytes(StandardCharsets.UTF_8), SalesImportType.SALES, "ZOMATO", ist, now))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void marksInvalidDatesFutureDatesNegativeAndPrecisionAndBlankRefs() {
        String csv = """
                external_reference,sale_date,gross_amount
                ,2026-12-15,100.00
                ZOM-2,not-a-date,100.00
                ZOM-3,2027-01-01,100.00
                ZOM-4,2026-12-15,-10.00
                ZOM-5,2026-12-15,10.123
                """;
        List<ParsedRowResult> rows = parser.parse(csv.getBytes(StandardCharsets.UTF_8), SalesImportType.SALES, "ZOMATO", ist, now);
        assertThat(rows).hasSize(5);
        assertThat(rows).allSatisfy(r -> assertThat(r.status()).isEqualTo(SalesImportRowStatus.INVALID));
        assertThat(rows.get(0).errorMessage()).contains("external_reference is required");
        assertThat(rows.get(1).errorMessage()).contains("invalid date format");
        assertThat(rows.get(2).errorMessage()).contains("cannot be in the future");
        assertThat(rows.get(3).errorMessage()).contains("cannot be negative");
        assertThat(rows.get(4).errorMessage()).contains("more than 2 decimal places");
    }

    @Test
    void handlesUtf8BomRejectsBinaryNulAndEnforcesRowLimit() {
        String withBom = "\uFEFFexternal_reference,sale_date,gross_amount\nZOM-BOM,2026-12-15,250.00\n";
        List<ParsedRowResult> bomRows = parser.parse(withBom.getBytes(StandardCharsets.UTF_8), SalesImportType.SALES, "ZOMATO", ist, now);
        assertThat(bomRows).hasSize(1);
        assertThat(bomRows.get(0).status()).isEqualTo(SalesImportRowStatus.VALID);

        byte[] binaryWithNul = new byte[]{'a', 0x00, 'b'};
        assertThatThrownBy(() -> parser.parse(binaryWithNul, SalesImportType.SALES, "ZOMATO", ist, now))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("NUL");

        StringBuilder tooMany = new StringBuilder("external_reference,sale_date,gross_amount\n");
        for (int i = 1; i <= 2001; i++) {
            tooMany.append("REF-").append(i).append(",2026-12-15,100.00\n");
        }
        assertThatThrownBy(() -> parser.parse(tooMany.toString().getBytes(StandardCharsets.UTF_8), SalesImportType.SALES, "ZOMATO", ist, now))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("2000");
    }

    @Test
    void marksIntraFileDuplicatesAfterFirstValidOccurrence() {
        String csv = """
                external_reference,sale_date,gross_amount
                ZOM-DUP,2026-12-15,100.00
                ZOM-DUP,2026-12-15,100.00
                """;
        List<ParsedRowResult> rows = parser.parse(csv.getBytes(StandardCharsets.UTF_8), SalesImportType.SALES, "ZOMATO", ist, now);
        assertThat(rows.get(0).status()).isEqualTo(SalesImportRowStatus.VALID);
        assertThat(rows.get(1).status()).isEqualTo(SalesImportRowStatus.DUPLICATE_IN_FILE);
    }

    @Test
    void rejectsOversizedEmptyHeaderOnlyAndInvalidUtf8Files() {
        byte[] oversized = new byte[(int) ExternalSalesCsvParser.MAX_FILE_SIZE_BYTES + 1];
        assertThatThrownBy(() -> parser.parse(oversized, SalesImportType.SALES, "ZOMATO", ist, now))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("5 MB");

        assertThatThrownBy(() -> parser.parse(new byte[0], SalesImportType.SALES, "ZOMATO", ist, now))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("empty");

        String headerOnly = "external_reference,sale_date,gross_amount\n";
        assertThatThrownBy(() -> parser.parse(headerOnly.getBytes(StandardCharsets.UTF_8), SalesImportType.SALES, "ZOMATO", ist, now))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("no data rows");

        byte[] invalidUtf8 = new byte[]{(byte) 0xFF, (byte) 0xFE, (byte) 0xFD};
        assertThatThrownBy(() -> parser.parse(invalidUtf8, SalesImportType.SALES, "ZOMATO", ist, now))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("UTF-8");
    }
}
