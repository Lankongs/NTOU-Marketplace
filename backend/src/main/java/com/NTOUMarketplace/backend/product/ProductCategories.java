package com.NTOUMarketplace.backend.product;

import java.util.LinkedHashSet;
import java.util.List;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 商品種類（標籤）的單一資料來源。
 * 欲新增或調整商品種類，只需於 {@link #DEFAULT_CATEGORIES} 增減項目，
 * 或於 application.properties 設定 app.product.categories（以逗號分隔）。
 */
@Component
public class ProductCategories {

    public static final String DEFAULT_ALL_LABEL = "推薦";

    public static final List<String> DEFAULT_CATEGORIES = List.of(
        "娛樂",
        "運動",
        "服飾",
        "彩妝",
        "電子",
        "書籍",
        "其他"
    );

    private final List<String> categories;

    public ProductCategories() {
        this.categories = DEFAULT_CATEGORIES;
    }

    @Autowired
    public ProductCategories(@Value("${app.product.categories:}") List<String> configured) {
        List<String> normalized = normalize(configured);
        this.categories = normalized.isEmpty() ? DEFAULT_CATEGORIES : normalized;
    }

    public List<String> getCategories() {
        return categories;
    }

    /**
     * 清洗種類清單：去除前後空白、忽略 null／空白／預設全站標籤（「推薦」），並保序去重。
     */
    public static List<String> normalize(List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        LinkedHashSet<String> cleaned = new LinkedHashSet<>();
        for (String item : raw) {
            if (item == null) {
                continue;
            }
            String trimmed = item.trim();
            if (!trimmed.isEmpty() && !DEFAULT_ALL_LABEL.equals(trimmed)) {
                cleaned.add(trimmed);
            }
        }
        return List.copyOf(cleaned);
    }
}
