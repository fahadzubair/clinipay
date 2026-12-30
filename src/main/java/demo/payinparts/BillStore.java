package demo.payinparts;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Component;

/** Saves a bill, encrypting the patient's name and treatment on the way in. */
@Component
public class BillStore {
    private final JdbcClient db;
    private final FieldCipher cipher;

    public BillStore(JdbcClient db, FieldCipher cipher) {
        this.db = db;
        this.cipher = cipher;
    }

    public void add(long clinicId, String reference, String patient, String description, long totalCents) {
        KeyHolder patientId = new GeneratedKeyHolder();
        db.sql("INSERT INTO patient (name_encrypted) VALUES (?)").param(cipher.encrypt(patient)).update(patientId, "id");
        db.sql("INSERT INTO bill (clinic_id, patient_id, reference, description_encrypted, total_cents) VALUES (?, ?, ?, ?, ?)")
                .params(clinicId, patientId.getKey(), reference, cipher.encrypt(description), totalCents)
                .update();
    }
}
