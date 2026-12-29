package com.faster.backend.service;

import com.faster.backend.dto.BrowseResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Finds items, categories and stores by name in PostgreSQL. Small typing
 * mistakes are fine, and common dishes are found in Arabic and in English.
 * It only looks in the stores it is given.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class StoreSearchService {

    static final int MIN_LENGTH = 2;
    private static final int MAX_LENGTH = 64;
    private static final int MAX_ITEMS = 20;
    private static final int MAX_STORES = 20;
    private static final int MAX_CATEGORIES = 6;
    private static final long SLOW_MS = 300;

    // The same dish as people write it. In the spelling of clean() and
    // search_text(): small letters, plain Arabic letters.
    private static final List<Set<String>> SAME = List.of(
            Set.of("shawarma", "shawerma", "chawarma", "شاورما"),
            Set.of("burger", "hamburger", "برغر", "برجر", "همبرغر"),
            Set.of("pizza", "بيتزا"),
            Set.of("manoushe", "manakish", "man2oushe", "mankoushe", "منقوشه", "مناقيش"),
            Set.of("zaatar", "za3tar", "زعتر"),
            Set.of("falafel", "فلافل"),
            Set.of("hummus", "hommos", "حمص"),
            Set.of("foul", "fool", "فول"),
            Set.of("chicken", "djej", "دجاج"),
            Set.of("taouk", "tawook", "طاووق"),
            Set.of("kebab", "kabab", "كباب"),
            Set.of("kafta", "kofta", "كفته"),
            Set.of("meat", "lahme", "لحم", "لحمه"),
            Set.of("fish", "samak", "سمك"),
            Set.of("salad", "salata", "سلطه"),
            Set.of("tabbouleh", "tabouleh", "تبوله"),
            Set.of("fattoush", "فتوش"),
            Set.of("sandwich", "سندويش", "ساندويش"),
            Set.of("fries", "batata", "بطاطا"),
            Set.of("cheese", "jebne", "جبنه"),
            Set.of("bread", "khebez", "خبز"),
            Set.of("cake", "gateau", "كيك", "قالب"),
            Set.of("knefe", "knafeh", "kunafa", "كنافه"),
            Set.of("sweets", "helou", "حلويات", "حلو"),
            Set.of("ice cream", "bouza", "بوظه"),
            Set.of("coffee", "ahwe", "قهوه"),
            Set.of("tea", "chai", "شاي"),
            Set.of("juice", "عصير"),
            Set.of("water", "مياه", "ماء"));

    private final NamedParameterJdbcTemplate jdbc;

    record Hits(List<BrowseResult.CategoryHit> categories, List<Long> storeIds, List<ItemRow> items) {
        boolean isEmpty() {
            return items.isEmpty() && storeIds.isEmpty();
        }
    }

    record ItemRow(Long id, String name, BigDecimal price, String imageUrl, Long storeId) {
    }

    /** Only letters, digits and single spaces, so nothing in it is a pattern. */
    static String clean(String query) {
        if (query == null) {
            return "";
        }
        String words = query.length() > MAX_LENGTH ? query.substring(0, MAX_LENGTH) : query;
        return words.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{M}\\p{N}]+", " ").trim();
    }

    @Transactional(readOnly = true)
    public Hits search(String words, List<Long> storeIds) {
        if (storeIds.isEmpty()) {
            return new Hits(List.of(), List.of(), List.of());
        }
        long start = System.nanoTime();

        // How different a word may be, and an end for a search that takes too
        // long. Both only for this transaction.
        jdbc.getJdbcTemplate().execute("SET LOCAL pg_trgm.word_similarity_threshold = 0.5");
        jdbc.getJdbcTemplate().execute("SET LOCAL statement_timeout = 3000");

        List<String> spellings = jdbc.queryForList(
                "SELECT search_text(s) FROM unnest(:spellings) WITH ORDINALITY AS t(s, n) ORDER BY n",
                new MapSqlParameterSource("spellings", spellings(words).toArray(String[]::new)),
                String.class);

        // Looking for similar words is slow and less exact: only when nobody
        // has the word itself. Three letters are too few to tell a typing
        // mistake from another word.
        Hits hits = search(spellings, storeIds, false);
        if (hits.isEmpty() && spellings.get(0).length() > 3) {
            hits = search(spellings, storeIds, true);
        }

        long ms = (System.nanoTime() - start) / 1_000_000;
        if (hits.isEmpty()) {
            log.info("Search without a result: \"{}\"", words);
        }
        if (ms > SLOW_MS) {
            log.warn("Slow search: {} ms in {} stores", ms, storeIds.size());
        }
        return hits;
    }

    private Hits search(List<String> spellings, List<Long> storeIds, boolean similar) {
        MapSqlParameterSource values = new MapSqlParameterSource()
                .addValue("stores", storeIds.toArray(Long[]::new))
                .addValue("words", spellings.get(0))
                .addValue("first", spellings.get(0) + "%");

        List<Long> categoryIds = jdbc.queryForList("SELECT c.id FROM categories c"
                        + " WHERE c.merchant_id = ANY(:stores) AND c.is_active IS NOT FALSE"
                        + " AND " + matches("c.search_name", spellings, similar, values),
                values, Long.class);
        values.addValue("categories", categoryIds.toArray(Long[]::new));

        String sellable = " FROM items i JOIN categories c ON c.id = i.category_id"
                + " WHERE i.merchant_id = ANY(:stores) AND c.is_active IS NOT FALSE"
                + " AND i.is_available IS NOT FALSE AND i.is_snoozed IS NOT TRUE"
                + " AND coalesce(i.stock_quantity, -1) <> 0";

        // An item with the word in its own name before one that is only in
        // such a category.
        Set<Long> sellers = new HashSet<>();
        List<ItemRow> items = jdbc.query("WITH hits AS MATERIALIZED (SELECT i.id, i.name,"
                        + " i.image_url, i.merchant_id, i.search_name,"
                        + " i.price + greatest(coalesce(i.service_fee, 0), 0) AS price,"
                        + " NOT " + matches("i.search_name", spellings, similar, values) + " AS by_category"
                        + sellable + " AND (" + matches("i.search_name", spellings, similar, values)
                        + " OR i.category_id = ANY(:categories)))"
                        + " SELECT *, (SELECT array_agg(DISTINCT merchant_id) FROM hits) AS sellers"
                        + " FROM hits ORDER BY " + rank("search_name", similar)
                        + ", by_category, id LIMIT " + MAX_ITEMS,
                values,
                (row, n) -> {
                    if (n == 0) {
                        sellers.addAll(List.of((Long[]) row.getArray("sellers").getArray()));
                    }
                    return new ItemRow(row.getLong("id"), row.getString("name"),
                            row.getBigDecimal("price"), row.getString("image_url"),
                            row.getLong("merchant_id"));
                });
        values.addValue("sellers", sellers.toArray(Long[]::new));

        List<BrowseResult.CategoryHit> categories = categoryIds.isEmpty() ? List.of() : jdbc.query(
                "SELECT min(c.name) AS name, min(c.icon) AS icon,"
                        + " count(DISTINCT c.merchant_id) AS stores"
                        + sellable + " AND i.category_id = ANY(:categories)"
                        + " GROUP BY c.search_name ORDER BY stores DESC, name"
                        + " LIMIT " + MAX_CATEGORIES,
                values, (row, n) -> new BrowseResult.CategoryHit(row.getString("name"),
                        row.getString("icon"), row.getLong("stores")));

        // By its own name first, then the stores that sell it.
        String byName = matches("u.search_name", spellings, similar, values);
        List<Long> stores = jdbc.queryForList("SELECT u.id FROM (SELECT id,"
                        + " search_text(full_name) AS search_name FROM users"
                        + " WHERE id = ANY(:stores)) u"
                        + " WHERE " + byName + " OR u.id = ANY(:sellers)"
                        + " ORDER BY " + byName + " DESC, " + rank("u.search_name", similar)
                        + ", array_position(:stores, u.id) LIMIT " + MAX_STORES,
                values, Long.class);
        return new Hits(categories, stores, items);
    }

    private static String rank(String column, boolean similar) {
        return column + " LIKE :first DESC"
                + (similar ? ", word_similarity(:words, " + column + ") DESC" : "");
    }

    // All words of one spelling, in any order; or nearly the same word.
    private static String matches(String column, List<String> spellings, boolean similar,
            MapSqlParameterSource values) {
        List<String> any = new ArrayList<>();
        for (int i = 0; i < spellings.size(); i++) {
            List<String> all = new ArrayList<>();
            String[] words = spellings.get(i).split(" ");
            for (int w = 0; w < words.length; w++) {
                String name = "s" + i + "w" + w;
                values.addValue(name, "%" + words[w] + "%");
                all.add(column + " LIKE :" + name);
            }
            any.add("(" + String.join(" AND ", all) + ")");
        }
        if (similar) {
            any.add(":words <% " + column);
        }
        return "(" + String.join(" OR ", any) + ")";
    }

    static List<String> spellings(String words) {
        List<String> spellings = new ArrayList<>(List.of(words));
        String plain = plainArabic(words);
        for (Set<String> same : SAME) {
            if (same.contains(plain)) {
                same.stream().filter(other -> !other.equals(plain)).forEach(spellings::add);
            }
        }
        return spellings;
    }

    // Like search_text() in the database.
    private static String plainArabic(String text) {
        return text.replaceAll("[\\u064B-\\u0652\\u0640]", "")
                .replaceAll("[أإآٱ]", "ا").replace('ى', 'ي').replace('ة', 'ه')
                .replace('ؤ', 'و').replace('ئ', 'ي');
    }
}
