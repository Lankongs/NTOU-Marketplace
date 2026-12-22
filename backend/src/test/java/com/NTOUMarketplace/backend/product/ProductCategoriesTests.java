package com.NTOUMarketplace.backend.product;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.NTOUMarketplace.backend.auth.MemberRepository;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class ProductCategoriesTests {

    @Test
    void defaultCategoriesMatchExpectedOrder() {
        ProductCategories categories = new ProductCategories();
        assertEquals(List.of("娛樂", "運動", "服飾", "彩妝", "電子"), categories.getCategories());
    }

    @Test
    void configuredCategoriesAreTrimmedDeduplicatedAndExcludeDefaultAllLabel() {
        ProductCategories categories = new ProductCategories(
            Arrays.asList(" 推薦 ", " 二手書 ", "", null, "電子", "二手書", "生活用品")
        );
        assertEquals(List.of("二手書", "電子", "生活用品"), categories.getCategories());
    }

    @Test
    void emptyOrInvalidConfiguredCategoriesFallbackToDefault() {
        ProductCategories blank = new ProductCategories(Arrays.asList(" ", null, "推薦"));
        assertEquals(ProductCategories.DEFAULT_CATEGORIES, blank.getCategories());

        ProductCategories empty = new ProductCategories(List.of());
        assertEquals(ProductCategories.DEFAULT_CATEGORIES, empty.getCategories());
    }

    @Test
    void categoriesEndpointReturnsDefaultJsonArray() throws Exception {
        MockMvc mockMvc = buildMockMvc(new ProductCategories());

        mockMvc.perform(get("/api/products/categories"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("application/json"))
            .andExpect(jsonPath("$.length()").value(5))
            .andExpect(jsonPath("$[0]").value("娛樂"))
            .andExpect(jsonPath("$[4]").value("電子"));
    }

    @Test
    void categoriesEndpointReflectsCustomCategories() throws Exception {
        MockMvc mockMvc = buildMockMvc(new ProductCategories(List.of("娛樂", "運動", "二手書", "生活用品")));

        mockMvc.perform(get("/api/products/categories"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(4))
            .andExpect(jsonPath("$[2]").value("二手書"))
            .andExpect(jsonPath("$[3]").value("生活用品"));
    }

    private static MockMvc buildMockMvc(ProductCategories productCategories) {
        ProductController controller = new ProductController(
            mock(ProductService.class),
            mock(ProductDeletionService.class),
            mock(AuctionService.class),
            mock(AuctionStreamService.class),
            mock(DirectProductStreamService.class),
            mock(ProductCatalogStreamService.class),
            mock(MemberRepository.class),
            productCategories
        );
        return MockMvcBuilders.standaloneSetup(controller).build();
    }
}
