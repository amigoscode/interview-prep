package com.amigoscode.interview.todo;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.web.servlet.MockMvc;

import javax.sql.DataSource;

import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.notNullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Task 12: the full request/response cycle with the real context and H2, written the way the task
 * asks (@SpringBootTest + @AutoConfigureMockMvc + MockMvc matchers). The seed data is restored before
 * each test instead of rolling back a test transaction, because a rollback would hide a delete that
 * breaks a foreign key: nothing is flushed until commit.
 */
@SpringBootTest
@AutoConfigureMockMvc
class TodoControllerIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DataSource dataSource;

    @BeforeEach
    void restoreSeedData() {
        jdbc.execute("SET REFERENTIAL_INTEGRITY FALSE");
        jdbc.execute("TRUNCATE TABLE comments");
        jdbc.execute("TRUNCATE TABLE todos");
        jdbc.execute("TRUNCATE TABLE users");
        jdbc.execute("SET REFERENTIAL_INTEGRITY TRUE");
        new ResourceDatabasePopulator(new ClassPathResource("data.sql")).execute(dataSource);
    }

    @Test
    void getAllTodosReturnsTheSeedData() throws Exception {
        mockMvc.perform(get("/api/todos"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.content", hasSize(12)))
                .andExpect(jsonPath("$.content[0].title").value("Buy groceries"))
                .andExpect(jsonPath("$.content[0].user.username").value("johndoe"))
                .andExpect(jsonPath("$.content[0].comments", hasSize(1)))
                .andExpect(jsonPath("$.page.totalElements").value(12));
    }

    @Test
    void postCreatesATodo() throws Exception {
        mockMvc.perform(post("/api/todos")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"title": "Learn Docker", "description": "Complete the Docker tutorial",
                                 "priority": "MEDIUM", "dueDate": "2024-08-01", "user": {"id": 1}}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(13))
                .andExpect(jsonPath("$.title").value("Learn Docker"))
                .andExpect(jsonPath("$.completed").value(false))
                .andExpect(jsonPath("$.createdAt", notNullValue()))
                .andExpect(jsonPath("$.user.username").value("johndoe"));

        mockMvc.perform(get("/api/todos/13"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Learn Docker"));
    }

    @Test
    void postWithoutATitleIs400() throws Exception {
        mockMvc.perform(post("/api/todos").contentType(MediaType.APPLICATION_JSON).content("{\"priority\": \"LOW\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.title").value("title is required"));
    }

    @Test
    void deleteRemovesATodo() throws Exception {
        mockMvc.perform(delete("/api/todos/1"))
                .andExpect(status().isNoContent())
                .andExpect(header().doesNotExist("Content-Type"));

        mockMvc.perform(get("/api/todos/1")).andExpect(status().isNotFound());
        mockMvc.perform(get("/api/todos")).andExpect(jsonPath("$.content", hasSize(11)));
    }

    @Test
    void deleteOfAnUnknownTodoIs404() throws Exception {
        mockMvc.perform(delete("/api/todos/999"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404));
    }

    private static org.springframework.test.web.servlet.result.ContentResultMatchers content() {
        return org.springframework.test.web.servlet.result.MockMvcResultMatchers.content();
    }

}
