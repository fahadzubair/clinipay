package demo.payinparts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;

@SpringBootTest
class BillUploadTest {
    private static final String HEADER = "reference,patient,description,amount\n";

    @Autowired BillUpload upload;
    @Autowired JdbcClient db;
    @Autowired FieldCipher cipher;
    @Autowired DemoData demoData;

    @BeforeEach
    void startClean() {
        demoData.reset();
    }

    @Test
    void addsGoodBillsWithExactAmounts() {
        var result = send(HEADER + "A-1,Ana Madeup,Blood tests,184.50\nA-2,\"Pretend, Sam\",\"X-ray, wrist\",320\n", true);
        assertThat(result.problems()).isEmpty();
        assertThat(result.totalCents()).isEqualTo(50_450);
        String treatment = db.sql("SELECT description_encrypted FROM bill WHERE reference = 'A-2'").query(String.class).single();
        assertThat(treatment).doesNotContain("X-ray");
        assertThat(cipher.decrypt(treatment)).isEqualTo("X-ray, wrist");
        assertThat(db.sql("SELECT name_encrypted FROM patient").query(String.class).list())
                .noneMatch(s -> s.contains("Ana"));
    }

    @Test
    void theLongestAllowedTextStillFitsOnceEncrypted() {
        assertThat(send(HEADER + "A-1," + "語".repeat(100) + "," + "語".repeat(200) + ",20\n", true).saved()).isTrue();
    }

    @Test
    void checkingAFileSavesNothing() {
        long before = bills();
        assertThat(send(HEADER + "A-1,Ana Madeup,Blood tests,184.50\n", false).saved()).isFalse();
        assertThat(bills()).isEqualTo(before);
    }

    @Test
    void oneBadRowStopsTheWholeFile() {
        long before = bills();
        var result = send(HEADER + "A-1,Ana Madeup,Blood tests,184.50\nA-2,Sam Pretend,X-ray,-5\nA-1,Kim Fake,Scan,10\n", true);
        assertThat(result.saved()).isFalse();
        assertThat(result.problems()).extracting(BillUpload.Problem::row).containsExactly(3L, 4L);
        assertThat(result.problems().toString()).doesNotContain("Sam", "Kim");
        assertThat(bills()).isEqualTo(before);
    }

    @Test
    void sendingTheSameFileTwiceDoesNotDuplicateBills() {
        String file = HEADER + "A-1,Ana Madeup,Blood tests,184.50\n";
        send(file, true);
        assertThat(send(file, true).problems()).hasSize(1);
        assertThat(upload.upload(2, "tester", file.getBytes(StandardCharsets.UTF_8), true).saved()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "0", "0.99", "1.999", "1e5", "$20", "1,000", "99999999"})
    void refusesUnclearAmounts(String amount) {
        assertThat(send(HEADER + "A-1,Ana Madeup,Blood tests,\"" + amount + "\"\n", true).problems()).hasSize(1);
    }

    @Test
    void acceptsExcelFilesAndExplainsUnreadableOnes() {
        assertThat(send("\uFEFF" + HEADER + "A-1,Ana Madeup,Blood tests,20\r\n", true).saved()).isTrue();
        assertThatThrownBy(() -> send("name,amount\nAna,20\n", true)).hasMessageContaining("first row must be");
        assertThatThrownBy(() -> send("", true)).hasMessageContaining("first row must be");
        assertThatThrownBy(() -> send(HEADER + "A-9,\"broken\"quote,Test,20\n", true)).hasMessageContaining("could not be read");
        byte[] oldEncoding = (HEADER + "A-3,José,Test,20\n").getBytes(Charset.forName("windows-1252"));
        assertThatThrownBy(() -> upload.upload(1, "tester", oldEncoding, true)).hasMessageContaining("UTF-8");
        assertThatThrownBy(() -> upload.upload(1, "tester", new byte[BillUpload.MAX_BYTES + 1], true))
                .hasMessageContaining("too big");
    }

    private BillUpload.Result send(String csv, boolean save) {
        return upload.upload(1, "tester", csv.getBytes(StandardCharsets.UTF_8), save);
    }

    private long bills() {
        return db.sql("SELECT COUNT(*) FROM bill").query(Long.class).single();
    }
}
