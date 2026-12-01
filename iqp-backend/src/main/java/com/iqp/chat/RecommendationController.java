package com.iqp.chat;

import com.iqp.common.api.R;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/recommendations")
@RequiredArgsConstructor
public class RecommendationController {

    private final RecommendationService recommendationService;

    /** 猜你想问：数据源切换 / 新会话时调用（datasourceId 空 = 自动模式，仅指标模板） */
    @GetMapping
    public R<List<String>> recommend(@RequestParam(required = false) Long datasourceId) {
        return R.ok(recommendationService.recommend(datasourceId));
    }
}
