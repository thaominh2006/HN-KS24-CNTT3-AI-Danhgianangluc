package vn.rikkei.libra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItems;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class Tier1BugFixesTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void b1_searchMatchesTitleOrAuthorCaseInsensitive() throws Exception {
        mvc.perform(get("/api/books").param("keyword", "holmes"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].title").value("Sherlock Holmes Toàn Tập"));

        mvc.perform(get("/api/books").param("keyword", "hawking"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.content[*].title",
                        hasItems("Lược Sử Thời Gian", "Vũ Trụ Trong Vỏ Hạt Dẻ")));

        mvc.perform(get("/api/books").param("keyword", "DOYLE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].author").value("Arthur Conan Doyle"));
    }

    @Test
    void b2_createLoanSetsDueDateToBorrowedAtPlus14Days() throws Exception {
        MvcResult result = mvc.perform(post("/api/loans")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"bookId\": 3, \"readerEmail\": \"reader@example.com\"}"))
                .andExpect(status().isCreated())
                .andReturn();

        JsonNode json = objectMapper.readTree(result.getResponse().getContentAsString());
        LocalDate borrowedAt = LocalDate.parse(json.get("borrowedAt").asText());
        LocalDate dueDate = LocalDate.parse(json.get("dueDate").asText());

        assertThat(dueDate).isEqualTo(borrowedAt.plusDays(14));
    }

    @Test
    void b3_returnLoanIncreasesAvailableCopiesByOne() throws Exception {
        MvcResult beforeResult = mvc.perform(get("/api/books/1"))
                .andExpect(status().isOk())
                .andReturn();
        int beforeCopies = objectMapper.readTree(beforeResult.getResponse().getContentAsString())
                .get("availableCopies").asInt();

        mvc.perform(post("/api/loans/1/return"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.returnedAt").isNotEmpty());

        mvc.perform(get("/api/books/1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.availableCopies").value(beforeCopies + 1));
    }
}

