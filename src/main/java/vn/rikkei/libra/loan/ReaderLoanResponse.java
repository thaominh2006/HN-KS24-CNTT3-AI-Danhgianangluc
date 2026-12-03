package vn.rikkei.libra.loan;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

public record ReaderLoanResponse(
        Long id,
        Long bookId,
        String bookTitle,
        LocalDate borrowedAt,
        LocalDate dueDate,
        LocalDate returnedAt,
        Integer renewCount,
        LoanStatus status,
        long overdueDays,
        long lateFee) {

    private static final long DAILY_LATE_FEE = 5000L;

    public static ReaderLoanResponse from(Loan loan, LocalDate today) {
        LoanStatus status = resolveStatus(loan, today);
        long overdueDays = resolveOverdueDays(loan, status, today);
        long lateFee = overdueDays * DAILY_LATE_FEE;
        return new ReaderLoanResponse(
                loan.getId(),
                loan.getBook().getId(),
                loan.getBook().getTitle(),
                loan.getBorrowedAt(),
                loan.getDueDate(),
                loan.getReturnedAt(),
                loan.getRenewCount(),
                status,
                overdueDays,
                lateFee);
    }

    private static LoanStatus resolveStatus(Loan loan, LocalDate today) {
        if (loan.getReturnedAt() != null) {
            return LoanStatus.RETURNED;
        }
        if (loan.getDueDate().isBefore(today)) {
            return LoanStatus.OVERDUE;
        }
        return LoanStatus.ACTIVE;
    }

    private static long resolveOverdueDays(Loan loan, LoanStatus status, LocalDate today) {
        return switch (status) {
            case OVERDUE -> ChronoUnit.DAYS.between(loan.getDueDate(), today);
            case RETURNED -> Math.max(0L, ChronoUnit.DAYS.between(loan.getDueDate(), loan.getReturnedAt()));
            case ACTIVE -> 0L;
        };
    }
}

