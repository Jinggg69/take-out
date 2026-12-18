package com.junzhou.test;

import com.junzhou.handler.GlobalExceptionHandler;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.sql.SQLIntegrityConstraintViolationException;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class CatalogNameConflictTest {
    @RestController
    static class CatalogProbe {
        @GetMapping("/duplicate/{table}")
        public void duplicate(@PathVariable String table) {
            String message = "Duplicate entry '901-店内 招牌' for key '" + table + ".idx_" + table + "_name'";
            throw new DuplicateKeyException("insert failed",
                    new SQLIntegrityConstraintViolationException(message, "23000", 1062));
        }
    }

    @ParameterizedTest
    @CsvSource({"category,分类", "dish,菜品", "setmeal,套餐"})
    void reportsSameMerchantNameConflictWithoutInternalIdentifiers(String table, String label) throws Exception {
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new CatalogProbe())
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        mvc.perform(get("/duplicate/" + table))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.msg").value(label + "名称已存在"));
    }
}
