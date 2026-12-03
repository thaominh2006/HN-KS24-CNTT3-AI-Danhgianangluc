package vn.rikkei.libra;

import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import vn.rikkei.libra.book.BookRepository;
import vn.rikkei.libra.loan.Loan;
import vn.rikkei.libra.loan.LoanRepository;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class Tier2FeaturesTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private LoanRepository loanRepository;

    @Autowired
    private BookRepository bookRepository;

    @Test
    void renewLoan_succeedsUpToTwoTimesAndAllowsDueDateEqualsToday() throws Exception {
        LocalDate today = LocalDate.now();

        mvc.perform(post("/api/loans/1/renew"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(1))
                .andExpect(jsonPath("$.bookId").value(1))
                .andExpect(jsonPath("$.bookTitle").value("Mắt Biếc"))
                .andExpect(jsonPath("$.readerEmail").value("an.nguyen@example.com"))
                .andExpect(jsonPath("$.borrowedAt").value(today.minusDays(5).toString()))
                .andExpect(jsonPath("$.dueDate").value(today.plusDays(16).toString()))
                .andExpect(jsonPath("$.returnedAt").value(nullValue()))
                .andExpect(jsonPath("$.renewCount").value(1));

        mvc.perform(post("/api/loans/1/renew"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dueDate").value(today.plusDays(23).toString()))
                .andExpect(jsonPath("$.renewCount").value(2));

        mvc.perform(post("/api/loans/1/renew"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.error").value("RENEW_LIMIT"));

        Loan dueTodayLoan = new Loan();
        dueTodayLoan.setBook(bookRepository.findById(3L).orElseThrow());
        dueTodayLoan.setReaderEmail("due.today@example.com");
        dueTodayLoan.setBorrowedAt(today.minusDays(14));
        dueTodayLoan.setDueDate(today);
        dueTodayLoan.setRenewCount(0);
        dueTodayLoan = loanRepository.saveAndFlush(dueTodayLoan);

        mvc.perform(post("/api/loans/{id}/renew", dueTodayLoan.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dueDate").value(today.plusDays(7).toString()))
                .andExpect(jsonPath("$.renewCount").value(1));
    }

    @Test
    void renewLoan_checksErrorsInRequiredOrder() throws Exception {
        // 1. Not found -> 404 NOT_FOUND
        mvc.perform(post("/api/loans/9999/renew"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("NOT_FOUND"));

        // 2. Returned (Loan 3 is both returned and overdue) -> 409 ALREADY_RETURNED
        mvc.perform(post("/api/loans/3/renew"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("ALREADY_RETURNED"));

        // 3. Overdue checked before renew limit -> 409 OVERDUE even with renewCount >= 2
        Loan overdueMaxed = loanRepository.findById(2L).orElseThrow();
        overdueMaxed.setRenewCount(2);
        loanRepository.saveAndFlush(overdueMaxed);

        mvc.perform(post("/api/loans/2/renew"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("OVERDUE"));
    }

    @Test
    void getReaderLoans_returnsSortedWithStatusOverdueDaysAndLateFee() throws Exception {
        LocalDate today = LocalDate.now();

        mvc.perform(get("/api/readers/an.nguyen@example.com/loans"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].id").value(2))
                .andExpect(jsonPath("$[0].bookId").value(2))
                .andExpect(jsonPath("$[0].bookTitle").value("Sherlock Holmes Toàn Tập"))
                .andExpect(jsonPath("$[0].borrowedAt").value(today.minusDays(20).toString()))
                .andExpect(jsonPath("$[0].dueDate").value(today.minusDays(6).toString()))
                .andExpect(jsonPath("$[0].returnedAt").value(nullValue()))
                .andExpect(jsonPath("$[0].renewCount").value(0))
                .andExpect(jsonPath("$[0].status").value("OVERDUE"))
                .andExpect(jsonPath("$[0].overdueDays").value(6))
                .andExpect(jsonPath("$[0].lateFee").value(30000))
                .andExpect(jsonPath("$[1].id").value(1))
                .andExpect(jsonPath("$[1].status").value("ACTIVE"))
                .andExpect(jsonPath("$[1].overdueDays").value(0))
                .andExpect(jsonPath("$[1].lateFee").value(0));

        // Returned late (Loan 3) + early return clamps overdueDays to 0
        Loan earlyReturn = new Loan();
        earlyReturn.setBook(bookRepository.findById(5L).orElseThrow());
        earlyReturn.setReaderEmail("binh.tran@example.com");
        earlyReturn.setBorrowedAt(today.minusDays(10));
        earlyReturn.setDueDate(today.plusDays(4));
        earlyReturn.setReturnedAt(today.minusDays(1));
        earlyReturn.setRenewCount(0);
        earlyReturn = loanRepository.saveAndFlush(earlyReturn);

        mvc.perform(get("/api/readers/binh.tran@example.com/loans"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(3)))
                .andExpect(jsonPath("$[0].id").value(3))
                .andExpect(jsonPath("$[0].status").value("RETURNED"))
                .andExpect(jsonPath("$[0].overdueDays").value(4))
                .andExpect(jsonPath("$[0].lateFee").value(20000))
                .andExpect(jsonPath("$[1].id").value(earlyReturn.getId()))
                .andExpect(jsonPath("$[1].status").value("RETURNED"))
                .andExpect(jsonPath("$[1].overdueDays").value(0))
                .andExpect(jsonPath("$[1].lateFee").value(0))
                .andExpect(jsonPath("$[2].id").value(4))
                .andExpect(jsonPath("$[2].status").value("ACTIVE"));
    }

    @Test
    void getReaderLoans_filtersStatusValidatesBadStatusAndHandlesNoLoans() throws Exception {
        mvc.perform(get("/api/readers/an.nguyen@example.com/loans").param("status", "OVERDUE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value(2));

        mvc.perform(get("/api/readers/an.nguyen@example.com/loans").param("status", "ACTIVE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value(1));

        mvc.perform(get("/api/readers/binh.tran@example.com/loans").param("status", "RETURNED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value(3));

        mvc.perform(get("/api/readers/nobody@example.com/loans"))
                .andExpect(status().isOk())
                .andExpect(content().json("[]"));

        mvc.perform(get("/api/readers/an.nguyen@example.com/loans").param("status", "INVALID"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.error").value("BAD_REQUEST"));
    }
}

