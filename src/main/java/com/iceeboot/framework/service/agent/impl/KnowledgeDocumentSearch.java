package com.iceeboot.framework.service.agent.impl;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.framework.vo.agent.AgentKnowledgeMatchVO;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** 无需外部服务的关键词检索。中文取相邻双字，英文和数字按词匹配。
 * @author CodeIcee
 */
final class KnowledgeDocumentSearch {
    private static final Pattern WORD = Pattern.compile("\\p{IsHan}+|[\\p{L}\\p{N}&&[^\\p{IsHan}]]+");
    private static final int MAX_TERMS = 20;

    /** 优先整句命中，再按不同检索词的覆盖数排序。只有第一片包含标题，避免同一标题刷满结果。 */
    static List<AgentKnowledgeMatchVO> search(JdbcTemplate database, long knowledgeId, String query, int limit) {
        return search(database, knowledgeId, query, limit, 1, null);
    }

    /** 先过滤授权文档，再进行匹配排序。空白名单不能被当作整库。 */
    static List<AgentKnowledgeMatchVO> search(JdbcTemplate database, long knowledgeId, String query,
            int limit, int minScore, List<Long> allowed) {
        if (allowed != null && allowed.isEmpty()) return List.of();
        if (query == null || query.isBlank() || query.length() > 500 || limit < 1 || limit > 10) {
            throw new IceeBootException(ResponseMessage.Agent.KNOWLEDGE_SEARCH_INVALID);
        }
        String phrase = query.strip().toLowerCase(Locale.ROOT);
        var terms = terms(phrase);
        if (terms.isEmpty()) throw new IceeBootException(ResponseMessage.Agent.KNOWLEDGE_SEARCH_INVALID);
        terms.remove(phrase);

        // 只有分词数量决定占位符数量，检索词全部参数化并按字面匹配。
        String score = "CASE WHEN LOCATE(?,search_text)>0 THEN 21 ELSE 0 END"
                + " + CASE WHEN LOCATE(?,search_text)>0 THEN 1 ELSE 0 END".repeat(terms.size());
        String scope = "";
        if (allowed != null) scope = " AND d.id IN (?" + ",?".repeat(allowed.size() - 1) + ")";
        String sql = """
                SELECT id,name,chunk_index,content,score FROM (
                    SELECT id,name,chunk_index,content,%s AS score FROM (
                        SELECT d.id,d.name,c.chunk_index,c.content,
                               LOWER(CASE WHEN c.chunk_index=1 THEN CONCAT(d.name,' ',c.content)
                                          ELSE c.content END) AS search_text
                        FROM t_agent_knowledge_document d JOIN t_agent_knowledge_chunk c ON c.document_id=d.id
                        WHERE d.knowledge_id=?%s
                    ) fragments
                ) ranked WHERE score>=? ORDER BY score DESC,id DESC,chunk_index LIMIT ?
                """.formatted(score, scope);
        var parameters = new ArrayList<Object>();
        parameters.add(phrase);
        parameters.addAll(terms);
        parameters.add(knowledgeId);
        if (allowed != null) parameters.addAll(allowed);
        parameters.add(minScore);
        parameters.add(limit);
        return database.query(sql, (row, index) -> new AgentKnowledgeMatchVO(row.getLong("id"),
                row.getString("name"), row.getInt("chunk_index"), row.getString("content"),
                row.getInt("score")), parameters.toArray());
    }

    /** 限制单次比较的词数，长问题保留完整短语加前二十个不同关键词。 */
    private static Set<String> terms(String phrase) {
        var terms = new LinkedHashSet<String>();
        var matcher = WORD.matcher(phrase);
        while (terms.size() < MAX_TERMS && matcher.find()) {
            String word = matcher.group();
            int[] characters = word.codePoints().toArray();
            if (characters.length < 2 || Character.UnicodeScript.of(characters[0]) != Character.UnicodeScript.HAN) {
                terms.add(word);
                continue;
            }
            for (int index = 0; index < characters.length - 1 && terms.size() < MAX_TERMS; index++) {
                terms.add(new String(characters, index, 2));
            }
        }
        return terms;
    }
}
