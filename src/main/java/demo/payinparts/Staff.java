package demo.payinparts;

import java.util.List;
import org.springframework.security.core.userdetails.User;

/** A signed-in staff member. Every query they trigger is limited to their own clinic. */
public class Staff extends User {
    private final long clinicId;
    private final String clinicName;

    public Staff(String username, String passwordHash, long clinicId, String clinicName) {
        super(username, passwordHash, List.of());
        this.clinicId = clinicId;
        this.clinicName = clinicName;
    }

    public long clinicId() {
        return clinicId;
    }

    public String clinicName() {
        return clinicName;
    }
}
