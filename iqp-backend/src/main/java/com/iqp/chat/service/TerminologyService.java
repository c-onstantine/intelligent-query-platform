package com.iqp.chat.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.iqp.common.service.AppConfigService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

import com.iqp.chat.entity.TerminologyEntity;
import com.iqp.chat.mapper.TerminologyMapper;
/**
 * 术语服务：字面匹配（主词/同义词命中）→ 注入 LLM prompt 口径说明 + 同义词扩展召回 query。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TerminologyService {

    private final TerminologyMapper terminologyMapper;
    private final AppConfigService appConfigService;

    public static class MatchedTerminology {
        private final TerminologyEntity term;
        private final String hitWord;

        public MatchedTerminology(TerminologyEntity term, String hitWord) {
            this.term = term;
            this.hitWord = hitWord;
        }

        public TerminologyEntity getTerm() {
            return term;
        }

        public String getHitWord() {
            return hitWord;
        }
    }

    /** 一次匹配同时产出口径块与同义词扩展后的 query（避免重复查库匹配） */
    public record Context(String promptBlock, String expandedQuestion) {
    }

    public Context context(Long datasourceId, String question) {
        List<MatchedTerminology> matched = match(datasourceId, question);
        return new Context(buildPromptBlock(matched), expand(matched, question));
    }

    /** 字面匹配：主词或任一同义词出现在 question 中（大小写不敏感）即命中 */
    public List<MatchedTerminology> match(Long datasourceId, String question) {
        if (question == null || question.isBlank()) {
            return List.of();
        }
        List<TerminologyEntity> terms = terminologyMapper.selectList(
                new LambdaQueryWrapper<TerminologyEntity>()
                        .eq(TerminologyEntity::getEnabled, 1)
                        .and(w -> w.eq(datasourceId != null, TerminologyEntity::getDatasourceId, datasourceId)
                                .or().isNull(TerminologyEntity::getDatasourceId)));
        if (terms.isEmpty()) {
            return List.of();
        }
        String lower = question.toLowerCase();
        List<MatchedTerminology> matched = new ArrayList<>();
        for (TerminologyEntity term : terms) {
            String hit = firstHit(term, lower);
            if (hit != null) {
                matched.add(new MatchedTerminology(term, hit));
            }
        }
        return matched;
    }

    /** 同义词扩展召回 query：命中术语的全部叫法追加到 question 后（开关 terminology.auto-expand） */
    public String expandQuery(Long datasourceId, String question) {
        return expand(match(datasourceId, question), question);
    }

    private String expand(List<MatchedTerminology> matched, String question) {
        if (matched.isEmpty() || !appConfigService.getBool("terminology.auto-expand", true)) {
            return question;
        }
        String lower = question.toLowerCase();
        StringBuilder sb = new StringBuilder(question);
        for (MatchedTerminology m : matched) {
            for (String word : words(m.getTerm())) {
                if (!lower.contains(word.toLowerCase())) {
                    sb.append(' ').append(word);
                }
            }
        }
        return sb.toString();
    }

    /** 术语块（注入 LLM prompt）：命中术语的口径说明 */
    public String buildPromptBlock(List<MatchedTerminology> matched) {
        if (matched == null || matched.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder("业务术语口径（务必按此口径理解问题）：\n");
        for (MatchedTerminology m : matched) {
            TerminologyEntity term = m.getTerm();
            sb.append("- ").append(term.getMainWord());
            if (term.getSynonyms() != null && !term.getSynonyms().isBlank()) {
                sb.append("（同义词：").append(term.getSynonyms()).append("）");
            }
            sb.append("：").append(term.getDescription()).append('\n');
        }
        return sb.toString();
    }

    private String firstHit(TerminologyEntity term, String lowerQuestion) {
        for (String word : words(term)) {
            if (lowerQuestion.contains(word.toLowerCase())) {
                return word;
            }
        }
        return null;
    }

    /** 术语的全部叫法：主词 + 同义词（去重、去空白） */
    public static List<String> words(TerminologyEntity term) {
        List<String> result = new ArrayList<>();
        if (term.getMainWord() != null && !term.getMainWord().isBlank()) {
            result.add(term.getMainWord().trim());
        }
        if (term.getSynonyms() != null && !term.getSynonyms().isBlank()) {
            for (String s : term.getSynonyms().split("[,，]")) {
                String word = s.trim();
                if (!word.isEmpty() && !result.contains(word)) {
                    result.add(word);
                }
            }
        }
        return result;
    }
}
