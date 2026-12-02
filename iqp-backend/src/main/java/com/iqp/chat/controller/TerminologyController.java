package com.iqp.chat.controller;

import org.springframework.security.access.prepost.PreAuthorize;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.iqp.common.api.R;
import com.iqp.common.exception.BizException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;

import com.iqp.chat.entity.TerminologyEntity;
import com.iqp.chat.mapper.TerminologyMapper;
@PreAuthorize("@authz.hasPermission('data:terminology')")
@RestController
@RequestMapping("/api/v1/terminologies")
@RequiredArgsConstructor
@Validated
public class TerminologyController {

    private final TerminologyMapper terminologyMapper;

    @GetMapping
    public R<List<TerminologyEntity>> list(@RequestParam(required = false) Long datasourceId,
                                           @RequestParam(required = false) String keyword) {
        return R.ok(terminologyMapper.selectList(new LambdaQueryWrapper<TerminologyEntity>()
                .eq(datasourceId != null, TerminologyEntity::getDatasourceId, datasourceId)
                .and(keyword != null && !keyword.isBlank(),
                        w -> w.like(TerminologyEntity::getMainWord, keyword)
                                .or().like(TerminologyEntity::getSynonyms, keyword))
                .orderByDesc(TerminologyEntity::getId)));
    }

    @Data
    public static class TerminologyReq {
        /** NULL = 全局术语 */
        private Long datasourceId;

        @NotBlank(message = "主术语不能为空")
        @Size(max = 128, message = "主术语长度不能超过128")
        private String mainWord;

        @Size(max = 512, message = "同义词长度不能超过512")
        private String synonyms;

        @NotBlank(message = "口径说明不能为空")
        private String description;
    }

    @PostMapping
    @Transactional
    public R<TerminologyEntity> create(@RequestBody @Valid TerminologyReq req) {
        TerminologyEntity entity = new TerminologyEntity();
        apply(entity, req);
        entity.setEnabled(1);
        terminologyMapper.insert(entity);
        return R.ok(entity);
    }

    @PutMapping("/{id}")
    @Transactional
    public R<TerminologyEntity> update(@PathVariable Long id, @RequestBody @Valid TerminologyReq req) {
        TerminologyEntity entity = require(id);
        apply(entity, req);
        terminologyMapper.updateById(entity);
        return R.ok(entity);
    }

    @DeleteMapping("/{id}")
    @Transactional
    public R<Void> delete(@PathVariable Long id) {
        require(id);
        terminologyMapper.deleteById(id);
        return R.ok();
    }

    @PostMapping("/{id}/toggle")
    @Transactional
    public R<TerminologyEntity> toggle(@PathVariable Long id) {
        TerminologyEntity entity = require(id);
        entity.setEnabled(entity.getEnabled() != null && entity.getEnabled() == 1 ? 0 : 1);
        terminologyMapper.updateById(entity);
        return R.ok(entity);
    }

    private void apply(TerminologyEntity entity, TerminologyReq req) {
        entity.setDatasourceId(req.getDatasourceId());
        entity.setMainWord(req.getMainWord().trim());
        entity.setSynonyms(normalizeSynonyms(req.getSynonyms(), entity.getMainWord()));
        entity.setDescription(req.getDescription().trim());
    }

    /** 同义词归一：逗号分隔、去空白、去与主词重复项 */
    private String normalizeSynonyms(String synonyms, String mainWord) {
        if (synonyms == null || synonyms.isBlank()) {
            return null;
        }
        List<String> result = new java.util.ArrayList<>();
        for (String s : synonyms.split("[,，]")) {
            String word = s.trim();
            if (!word.isEmpty() && !word.equals(mainWord) && !result.contains(word)) {
                result.add(word);
            }
        }
        return result.isEmpty() ? null : String.join(",", result);
    }

    private TerminologyEntity require(Long id) {
        TerminologyEntity entity = terminologyMapper.selectById(id);
        if (entity == null) {
            throw new BizException(404, "术语不存在");
        }
        return entity;
    }
}
