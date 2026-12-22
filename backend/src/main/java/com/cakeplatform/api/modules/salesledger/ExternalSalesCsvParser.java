package com.cakeplatform.api.modules.salesledger;

import com.cakeplatform.api.modules.salesledger.dto.ExternalSalesImportDtos.ParsedRefundRowPayload;
import com.cakeplatform.api.modules.salesledger.dto.ExternalSalesImportDtos.ParsedSaleRowPayload;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.apache.commons.csv.DuplicateHeaderMode;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.*;

@Component
public class ExternalSalesCsvParser {

    public static final long MAX_FILE_SIZE_BYTES = 5L * 1024L * 1024L; // 5 MB
    public static final int MAX_DATA_ROWS = 2000;

    private static final List<String> SALES_REQUIRED_HEADERS = List.of(
            "external_reference",
            "sale_date",
            "gross_amount"
    );

    private static final Set<String> SALES_ALLOWED_HEADERS = Set.of(
            "external_reference",
            "sale_date",
            "gross_amount",
            "discount_amount",
            "tax_amount",
            "delivery_charge",
            "platform_fee_amount",
            "gateway_fee_amount",
            "collection_source",
            "payment_method",
            "collected_amount"
    );

    private static final List<String> REFUNDS_REQUIRED_HEADERS = List.of(
            "external_reference",
            "external_refund_reference",
            "refund_amount",
            "refunded_at",
            "refund_payment_method",
            "reason"
    );

    private static final Set<String> VALID_PAYMENT_METHODS = Set.of("CASH", "UPI", "CARD", "OTHER");
    private static final Set<String> VALID_COLLECTION_SOURCES = Set.of(
            "BAKERY_DIRECT", "ZOMATO", "SWIGGY", "ONLINE_GATEWAY", "AGGREGATOR", "OTHER_AGGREGATOR"
    );

    private static final DateTimeFormatter SPACE_LOCAL_DT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm[:ss]");

    public record ParsedRowResult(
            int rowNumber,
            String externalReference,
            String externalRefundReference,
            SalesImportRowStatus status,
            String errorMessage,
            ParsedSaleRowPayload salePayload,
            ParsedRefundRowPayload refundPayload
    ) {}

    public String generateTemplateCsv(SalesImportType importType) {
        if (importType == SalesImportType.REFUNDS) {
            return String.join(",", REFUNDS_REQUIRED_HEADERS) + "\n"
                    + "EXT-ORD-1001,EXT-RFND-1001,200.00,2026-12-15T16:00:00,UPI,Damaged packaging refund\n";
        }
        return "external_reference,sale_date,gross_amount,discount_amount,tax_amount,delivery_charge,platform_fee_amount,gateway_fee_amount,collection_source,payment_method,collected_amount\n"
                + "EXT-ORD-1001,2026-12-15T14:30:00,1000.00,50.00,47.50,40.00,0.00,0.00,ZOMATO,UPI,1037.50\n";
    }

    public List<ParsedRowResult> parse(
            byte[] fileBytes,
            SalesImportType importType,
            String sourceChannel,
            ZoneId shopZone,
            Instant now
    ) {
        if (fileBytes == null || fileBytes.length == 0) {
            throw new IllegalArgumentException("Uploaded CSV file is empty");
        }
        if (fileBytes.length > MAX_FILE_SIZE_BYTES) {
            throw new IllegalArgumentException("CSV file exceeds maximum allowed size of 5 MB");
        }
        validateNoBinaryBytes(fileBytes);
        String content = decodeStrictUtf8(fileBytes);
        if (content.startsWith("\uFEFF")) {
            content = content.substring(1);
        }
        if (content.isBlank()) {
            throw new IllegalArgumentException("Uploaded CSV file is empty");
        }

        CSVFormat format = CSVFormat.RFC4180.builder()
                .setHeader()
                .setSkipHeaderRecord(true)
                .setIgnoreEmptyLines(true)
                .setTrim(true)
                .setDuplicateHeaderMode(DuplicateHeaderMode.DISALLOW)
                .build();

        List<CSVRecord> records;
        Map<String, String> normalizedHeaderLookup = new LinkedHashMap<>();
        try (CSVParser parser = format.parse(new StringReader(content))) {
            Map<String, Integer> rawHeaders = parser.getHeaderMap();
            if (rawHeaders == null || rawHeaders.isEmpty()) {
                throw new IllegalArgumentException("CSV header row is missing");
            }
            validateHeaders(rawHeaders.keySet(), importType, normalizedHeaderLookup);
            records = parser.getRecords();
        } catch (IllegalArgumentException ex) {
            if (ex.getMessage() != null && ex.getMessage().toLowerCase().contains("duplicate")) {
                throw new IllegalArgumentException("CSV contains duplicate header columns");
            }
            throw ex;
        } catch (IOException | UncheckedIOException | IllegalStateException ex) {
            throw new IllegalArgumentException("Malformed CSV structure or quoting: " + safeMsg(ex));
        }

        if (records.isEmpty()) {
            throw new IllegalArgumentException("CSV file contains headers only and no data rows");
        }
        if (records.size() > MAX_DATA_ROWS) {
            throw new IllegalArgumentException("CSV exceeds maximum allowed limit of " + MAX_DATA_ROWS + " data rows");
        }

        List<ParsedRowResult> results = new ArrayList<>(records.size());
        Set<String> seenKeys = new HashSet<>();

        int rowNum = 0;
        for (CSVRecord record : records) {
            rowNum++;
            if (!record.isConsistent()) {
                results.add(new ParsedRowResult(
                        rowNum, null, null, SalesImportRowStatus.INVALID,
                        "Row column count does not match header count", null, null
                ));
                continue;
            }
            if (importType == SalesImportType.SALES) {
                results.add(parseSaleRow(rowNum, record, normalizedHeaderLookup, sourceChannel, shopZone, now, seenKeys));
            } else {
                results.add(parseRefundRow(rowNum, record, normalizedHeaderLookup, shopZone, now, seenKeys));
            }
        }
        return results;
    }

    private ParsedRowResult parseSaleRow(
            int rowNum,
            CSVRecord record,
            Map<String, String> headerLookup,
            String sourceChannel,
            ZoneId shopZone,
            Instant now,
            Set<String> seenRefs
    ) {
        List<String> errors = new ArrayList<>();

        String extRef = getCell(record, headerLookup, "external_reference");
        if (extRef == null || extRef.isBlank()) {
            errors.add("external_reference is required");
        } else if (extRef.length() > 128) {
            errors.add("external_reference exceeds 128 characters");
        }

        Instant saleDate = parseDate(getCell(record, headerLookup, "sale_date"), "sale_date", shopZone, now, errors);
        BigDecimal gross = parseMoney(getCell(record, headerLookup, "gross_amount"), "gross_amount", true, false, null, errors);
        BigDecimal discount = parseMoney(getCell(record, headerLookup, "discount_amount"), "discount_amount", false, false, BigDecimal.ZERO, errors);
        BigDecimal tax = parseMoney(getCell(record, headerLookup, "tax_amount"), "tax_amount", false, true, null, errors);
        BigDecimal delivery = parseMoney(getCell(record, headerLookup, "delivery_charge"), "delivery_charge", false, false, BigDecimal.ZERO, errors);
        BigDecimal platformFee = parseMoney(getCell(record, headerLookup, "platform_fee_amount"), "platform_fee_amount", false, false, BigDecimal.ZERO, errors);
        BigDecimal gatewayFee = parseMoney(getCell(record, headerLookup, "gateway_fee_amount"), "gateway_fee_amount", false, false, BigDecimal.ZERO, errors);

        BigDecimal collected = parseMoney(getCell(record, headerLookup, "collected_amount"), "collected_amount", false, false, BigDecimal.ZERO, errors);
        String rawSource = getCell(record, headerLookup, "collection_source");
        String collectionSource = resolveCollectionSource(rawSource, sourceChannel, errors);
        String rawMethod = getCell(record, headerLookup, "payment_method");
        String paymentMethod = resolveOptionalPaymentMethod(rawMethod, collected, errors);

        if (!errors.isEmpty()) {
            return new ParsedRowResult(
                    rowNum,
                    truncateRef(extRef),
                    null,
                    SalesImportRowStatus.INVALID,
                    String.join("; ", errors),
                    null,
                    null
            );
        }

        String normalizedRef = extRef.trim();
        if (!seenRefs.add(normalizedRef)) {
            return new ParsedRowResult(
                    rowNum,
                    normalizedRef,
                    null,
                    SalesImportRowStatus.DUPLICATE_IN_FILE,
                    "Duplicate external_reference within file",
                    null,
                    null
            );
        }

        ParsedSaleRowPayload payload = new ParsedSaleRowPayload(
                normalizedRef, saleDate, gross, discount, tax, delivery,
                platformFee, gatewayFee, collectionSource, paymentMethod, collected
        );
        return new ParsedRowResult(rowNum, normalizedRef, null, SalesImportRowStatus.VALID, null, payload, null);
    }

    private ParsedRowResult parseRefundRow(
            int rowNum,
            CSVRecord record,
            Map<String, String> headerLookup,
            ZoneId shopZone,
            Instant now,
            Set<String> seenRefundRefs
    ) {
        List<String> errors = new ArrayList<>();

        String origRef = getCell(record, headerLookup, "external_reference");
        if (origRef == null || origRef.isBlank()) {
            errors.add("external_reference is required");
        } else if (origRef.length() > 128) {
            errors.add("external_reference exceeds 128 characters");
        }

        String refundRef = getCell(record, headerLookup, "external_refund_reference");
        if (refundRef == null || refundRef.isBlank()) {
            errors.add("external_refund_reference is required");
        } else if (refundRef.length() > 128) {
            errors.add("external_refund_reference exceeds 128 characters");
        }

        BigDecimal refundAmount = parseMoney(getCell(record, headerLookup, "refund_amount"), "refund_amount", true, false, null, errors);
        if (refundAmount != null && refundAmount.compareTo(BigDecimal.ZERO) <= 0) {
            errors.add("refund_amount must be greater than zero");
        }

        Instant refundedAt = parseDate(getCell(record, headerLookup, "refunded_at"), "refunded_at", shopZone, now, errors);

        String rawMethod = getCell(record, headerLookup, "refund_payment_method");
        String refundMethod = null;
        if (rawMethod == null || rawMethod.isBlank()) {
            errors.add("refund_payment_method is required");
        } else {
            String upper = rawMethod.trim().toUpperCase(Locale.ROOT);
            if (!VALID_PAYMENT_METHODS.contains(upper)) {
                errors.add("refund_payment_method must be one of CASH, UPI, CARD, OTHER");
            } else {
                refundMethod = upper;
            }
        }

        String reason = getCell(record, headerLookup, "reason");
        if (reason == null || reason.isBlank()) {
            errors.add("reason is required");
        } else if (reason.trim().length() > 500) {
            errors.add("reason exceeds 500 characters");
        }

        if (!errors.isEmpty()) {
            return new ParsedRowResult(
                    rowNum,
                    truncateRef(origRef),
                    truncateRef(refundRef),
                    SalesImportRowStatus.INVALID,
                    String.join("; ", errors),
                    null,
                    null
            );
        }

        String normalizedOrig = origRef.trim();
        String normalizedRefundRef = refundRef.trim();
        if (!seenRefundRefs.add(normalizedRefundRef)) {
            return new ParsedRowResult(
                    rowNum,
                    normalizedOrig,
                    normalizedRefundRef,
                    SalesImportRowStatus.DUPLICATE_IN_FILE,
                    "Duplicate external_refund_reference within file",
                    null,
                    null
            );
        }

        ParsedRefundRowPayload payload = new ParsedRefundRowPayload(
                normalizedOrig, normalizedRefundRef, refundAmount, refundedAt, refundMethod, reason.trim()
        );
        return new ParsedRowResult(rowNum, normalizedOrig, normalizedRefundRef, SalesImportRowStatus.VALID, null, null, payload);
    }

    private void validateHeaders(
            Set<String> rawHeaders,
            SalesImportType importType,
            Map<String, String> normalizedLookup
    ) {
        Set<String> allowed = (importType == SalesImportType.SALES)
                ? SALES_ALLOWED_HEADERS
                : new LinkedHashSet<>(REFUNDS_REQUIRED_HEADERS);
        List<String> required = (importType == SalesImportType.SALES)
                ? SALES_REQUIRED_HEADERS
                : REFUNDS_REQUIRED_HEADERS;

        for (String raw : rawHeaders) {
            String normalized = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
            if (normalized.isEmpty()) {
                throw new IllegalArgumentException("CSV contains an empty header column");
            }
            if (normalizedLookup.containsKey(normalized)) {
                throw new IllegalArgumentException("Duplicate CSV header: " + normalized);
            }
            if (!allowed.contains(normalized)) {
                throw new IllegalArgumentException("Unexpected CSV header: " + normalized);
            }
            normalizedLookup.put(normalized, raw);
        }

        for (String req : required) {
            if (!normalizedLookup.containsKey(req)) {
                throw new IllegalArgumentException("Missing required CSV header: " + req);
            }
        }
    }

    private void validateNoBinaryBytes(byte[] bytes) {
        for (byte b : bytes) {
            if (b == 0x00) {
                throw new IllegalArgumentException("Invalid file content: binary NUL byte detected");
            }
            int unsigned = b & 0xFF;
            if (unsigned < 0x20 && unsigned != '\r' && unsigned != '\n' && unsigned != '\t') {
                throw new IllegalArgumentException("Invalid file content: binary control character detected");
            }
        }
    }

    private String decodeStrictUtf8(byte[] bytes) {
        try {
            CharBuffer decoded = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes));
            return decoded.toString();
        } catch (CharacterCodingException ex) {
            throw new IllegalArgumentException("CSV file must be valid UTF-8 encoded text");
        }
    }

    private Instant parseDate(String raw, String field, ZoneId zone, Instant now, List<String> errors) {
        if (raw == null || raw.isBlank()) {
            errors.add(field + " is required");
            return null;
        }
        String trimmed = raw.trim();
        Instant parsed = null;
        try {
            parsed = Instant.parse(trimmed);
        } catch (DateTimeParseException ignored) {
            try {
                parsed = LocalDateTime.parse(trimmed, DateTimeFormatter.ISO_LOCAL_DATE_TIME).atZone(zone).toInstant();
            } catch (DateTimeParseException ignored2) {
                try {
                    parsed = LocalDateTime.parse(trimmed, SPACE_LOCAL_DT).atZone(zone).toInstant();
                } catch (DateTimeParseException ignored3) {
                    try {
                        parsed = LocalDate.parse(trimmed, DateTimeFormatter.ISO_LOCAL_DATE).atStartOfDay(zone).toInstant();
                    } catch (DateTimeParseException ignored4) {
                        errors.add(field + " has invalid date format (use ISO-8601 e.g. 2026-12-15T14:30:00 or 2026-12-15)");
                        return null;
                    }
                }
            }
        }
        if (parsed.isAfter(now)) {
            errors.add(field + " cannot be in the future");
            return null;
        }
        return parsed;
    }

    private BigDecimal parseMoney(
            String raw,
            String field,
            boolean required,
            boolean nullableWhenBlank,
            BigDecimal defaultValue,
            List<String> errors
    ) {
        if (raw == null || raw.isBlank()) {
            if (required) {
                errors.add(field + " is required");
                return null;
            }
            return nullableWhenBlank ? null : defaultValue;
        }
        try {
            BigDecimal bd = new BigDecimal(raw.trim());
            if (bd.scale() > 2) {
                errors.add(field + " cannot have more than 2 decimal places");
                return null;
            }
            if (bd.compareTo(BigDecimal.ZERO) < 0) {
                errors.add(field + " cannot be negative");
                return null;
            }
            return bd;
        } catch (NumberFormatException ex) {
            errors.add(field + " must be a valid decimal number");
            return null;
        }
    }

    private String resolveCollectionSource(String raw, String sourceChannel, List<String> errors) {
        if (raw == null || raw.isBlank()) {
            return switch (sourceChannel) {
                case "ZOMATO" -> "ZOMATO";
                case "SWIGGY" -> "SWIGGY";
                default -> "BAKERY_DIRECT";
            };
        }
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        if (!VALID_COLLECTION_SOURCES.contains(upper)) {
            errors.add("collection_source is invalid");
            return null;
        }
        return upper;
    }

    private String resolveOptionalPaymentMethod(String raw, BigDecimal collected, List<String> errors) {
        if (raw == null || raw.isBlank()) {
            if (collected != null && collected.compareTo(BigDecimal.ZERO) > 0) {
                return "OTHER";
            }
            return null;
        }
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        if (!VALID_PAYMENT_METHODS.contains(upper)) {
            errors.add("payment_method must be one of CASH, UPI, CARD, OTHER");
            return null;
        }
        return upper;
    }

    private String getCell(CSVRecord record, Map<String, String> headerLookup, String key) {
        String actualHeader = headerLookup.get(key);
        if (actualHeader == null || !record.isMapped(actualHeader)) {
            return null;
        }
        return record.get(actualHeader);
    }

    private String truncateRef(String ref) {
        if (ref == null) return null;
        String trimmed = ref.trim();
        return trimmed.length() > 128 ? trimmed.substring(0, 128) : trimmed;
    }

    private String safeMsg(Exception ex) {
        return ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName();
    }
}
