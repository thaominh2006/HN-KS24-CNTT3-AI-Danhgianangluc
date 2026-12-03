package vn.rikkei.libra.loan;

import java.util.Locale;
import vn.rikkei.libra.common.BadRequestException;

public enum LoanStatus {
    ACTIVE,
    OVERDUE,
    RETURNED;

    public static LoanStatus parseOptionalFilter(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return LoanStatus.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new BadRequestException("Trạng thái không hợp lệ: " + raw);
        }
    }
}

