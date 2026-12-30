package demo.payinparts;

import java.io.IOException;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Adds bills from a CSV file. One bad row stops the whole file, so a clinic never ends up with half of it. */
@Service
public class BillUpload {
    static final int MAX_BYTES = 256 * 1024;
    static final int MAX_ROWS = 1000;
    private static final List<String> COLUMNS = List.of("reference", "patient", "description", "amount");
    private static final Pattern REFERENCE = Pattern.compile("[A-Za-z0-9-]{1,40}");
    private static final Pattern AMOUNT = Pattern.compile("\\d{1,7}(\\.\\d{1,2})?");
    private static final long MIN_CENTS = 100;

    /** Messages never repeat a patient's name. */
    public record Problem(long row, String message) {}

    public record Result(int bills, long totalCents, List<Problem> problems, boolean saved) {}

    private record Row(String reference, String patient, String description, long cents) {}

    private final JdbcClient db;
    private final BillStore bills;
    private final AuditLog audit;

    public BillUpload(JdbcClient db, BillStore bills, AuditLog audit) {
        this.db = db;
        this.bills = bills;
        this.audit = audit;
    }

    @Transactional
    public Result upload(long clinicId, String who, byte[] file, boolean save) {
        List<Row> rows = new ArrayList<>();
        List<Problem> problems = new ArrayList<>();
        Set<String> used = new HashSet<>(
                db.sql("SELECT reference FROM bill WHERE clinic_id = ?").param(clinicId).query(String.class).list());
        for (CSVRecord record : read(file)) {
            long line = record.getRecordNumber() + 1; // the header is row 1
            try {
                Row row = parse(record);
                if (!used.add(row.reference())) {
                    throw new IllegalArgumentException("reference " + row.reference() + " is already used");
                }
                rows.add(row);
            } catch (IllegalArgumentException e) {
                problems.add(new Problem(line, e.getMessage()));
            }
        }
        long total = rows.stream().mapToLong(Row::cents).sum();
        boolean saving = save && problems.isEmpty();
        if (saving) {
            try {
                rows.forEach(r -> bills.add(clinicId, r.reference(), r.patient(), r.description(), r.cents()));
            } catch (DuplicateKeyException e) {
                throw new IllegalArgumentException("Someone just added one of these bills. Check the file again");
            }
            audit.record(clinicId, who, "UPLOAD", rows.size() + " bills added from a file");
        }
        return new Result(rows.size(), total, problems, saving);
    }

    private static List<CSVRecord> read(byte[] file) {
        if (file.length > MAX_BYTES) {
            throw new IllegalArgumentException("The file is too big. The limit is 256 KB");
        }
        String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(file)).toString();
        } catch (CharacterCodingException e) {
            throw new IllegalArgumentException("Save the file as \"CSV UTF-8\" and try again");
        }
        CSVFormat format = CSVFormat.DEFAULT.builder().setHeader().setSkipHeaderRecord(true).setTrim(true).get();
        // Excel puts an invisible mark at the start of the file.
        try (CSVParser parser = CSVParser.parse(new StringReader(text.replaceFirst("^\uFEFF", "")), format)) {
            if (!parser.getHeaderNames().equals(COLUMNS)) {
                throw new IllegalArgumentException("The first row must be: " + String.join(",", COLUMNS));
            }
            List<CSVRecord> records = parser.getRecords();
            if (records.isEmpty() || records.size() > MAX_ROWS) {
                throw new IllegalArgumentException("The file needs between 1 and " + MAX_ROWS + " bills");
            }
            return records;
        } catch (IOException | UncheckedIOException e) {
            throw new IllegalArgumentException("This file could not be read as CSV");
        }
    }

    private static Row parse(CSVRecord record) {
        if (!record.isConsistent()) {
            throw new IllegalArgumentException("needs exactly " + COLUMNS.size() + " columns");
        }
        String reference = record.get("reference");
        if (!REFERENCE.matcher(reference).matches()) {
            throw new IllegalArgumentException("reference must be 1 to 40 letters, numbers or dashes");
        }
        String patient = text(record, "patient", 100);
        String description = text(record, "description", 200);
        String amount = record.get("amount");
        if (!AMOUNT.matcher(amount).matches()) {
            throw new IllegalArgumentException("amount must look like 184.50");
        }
        long cents = new BigDecimal(amount).movePointRight(2).longValueExact();
        if (cents < MIN_CENTS) {
            throw new IllegalArgumentException("amount must be at least 1.00");
        }
        return new Row(reference, patient, description, cents);
    }

    private static String text(CSVRecord record, String column, int max) {
        String value = record.get(column);
        if (value.isBlank() || value.length() > max) {
            throw new IllegalArgumentException(column + " must be 1 to " + max + " characters");
        }
        return value;
    }
}
