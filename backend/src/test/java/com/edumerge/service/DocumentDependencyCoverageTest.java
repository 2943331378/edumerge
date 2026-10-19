package com.edumerge.service;

import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 级联删除覆盖度守护测试。
 *
 * <p>守护的是一类"不会报错的事故"：新增一张带 {@code doc_id} 的表，忘记加进删除逻辑，
 * 于是删文档后留下永久孤儿数据。父行是软删除，数据库 {@code ON DELETE CASCADE}
 * 永远不会触发，所以只能靠代码自觉 —— 本测试把"自觉"变成"构建失败"。
 *
 * <p>规则：{@code schema.sql} 里任何带 {@code doc_id}/{@code document_id} 列的表，
 * 必须在 {@link DocumentDependencyRegistry} 中明确表态（清理 或 保留+理由）。
 */
class DocumentDependencyCoverageTest {

    /** 匹配 CREATE TABLE 块的表名与列定义 */
    private static final Pattern TABLE_BLOCK =
            Pattern.compile("(?is)CREATE TABLE IF NOT EXISTS\\s+(\\w+)\\s*\\((.*?)\\)\\s*ENGINE");
    private static final Pattern DOC_COLUMN =
            Pattern.compile("(?im)^\\s*(doc_id|document_id)\\s+BIGINT");

    private String schema() throws Exception {
        try (InputStream in = getClass().getClassLoader().getResourceAsStream("db/schema.sql")) {
            assertNotNull(in, "schema.sql 必须在 classpath 上（src/main/resources/db/schema.sql）");
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /** schema 中所有直接引用文档的表 */
    private Set<String> docReferencingTables() throws Exception {
        Set<String> tables = new LinkedHashSet<>();
        Matcher m = TABLE_BLOCK.matcher(schema());
        while (m.find()) {
            String table = m.group(1);
            if (DOC_COLUMN.matcher(m.group(2)).find()) {
                tables.add(table);
            }
        }
        return tables;
    }

    @Test
    void everyDocReferencingTableIsDeclaredInRegistry() throws Exception {
        Set<String> referencing = docReferencingTables();
        assertFalse(referencing.isEmpty(), "解析 schema 失败：一张引用文档的表都没找到");

        List<String> undeclared = new ArrayList<>();
        for (String table : referencing) {
            if (!DocumentDependencyRegistry.isManaged(table)) {
                undeclared.add(table);
            }
        }

        assertTrue(undeclared.isEmpty(),
                "以下表引用了 documents 但未在 DocumentDependencyRegistry 中登记，"
                        + "删除文档会留下孤儿数据：请补充（清理 或 RETAINED+理由）→ " + undeclared);
    }

    @Test
    void registryHasNoGhostTables() throws Exception {
        Set<String> schemaTables = new LinkedHashSet<>();
        Matcher m = TABLE_BLOCK.matcher(schema());
        while (m.find()) {
            schemaTables.add(m.group(1));
        }

        List<String> ghosts = DocumentDependencyRegistry.DEPENDENCIES.stream()
                .map(DocumentDependencyRegistry.Dependency::table)
                .filter(t -> !schemaTables.contains(t))
                .toList();

        assertTrue(ghosts.isEmpty(), "登记表里存在 schema 中不存在的表（改名/删除后没同步）：" + ghosts);
    }

    @Test
    void retainedTablesMustExplainWhy() {
        List<DocumentDependencyRegistry.Dependency> retained = DocumentDependencyRegistry.DEPENDENCIES.stream()
                .filter(d -> d.kind() == DocumentDependencyRegistry.Kind.RETAINED)
                .toList();

        assertFalse(retained.isEmpty(), "auto_prepare_logs 应被显式保留，若规则变了请同步测试");
        retained.forEach(d -> assertTrue(d.note() != null && !d.note().isBlank(),
                "RETAINED 的表必须写明理由: " + d.table()));
    }

    @Test
    void cascadedTablesCoverTheHistoricalGap() {
        // 回归：这 8 张表曾被漏掉（slides/lectures/section_coverage/essay_submissions/
        // learner_memory/concept_documents/subject_documents/study_plan_items）
        List<String> mustHave = List.of(
                "slides", "slide_pages", "lectures", "lecture_scenes",
                "section_coverage", "essay_submissions", "learner_memory",
                "concept_documents", "subject_documents", "study_plan_items");
        assertTrue(DocumentDependencyRegistry.cascadedTables().containsAll(mustHave),
                "历史遗漏的表必须出现在级联清单里: " + DocumentDependencyRegistry.cascadedTables());
    }
}
