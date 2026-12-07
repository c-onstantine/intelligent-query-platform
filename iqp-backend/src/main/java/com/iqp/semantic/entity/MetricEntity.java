package com.iqp.semantic.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 缁熶竴鎸囨爣锛堝彇浠ｅ師瀛?娲剧敓/澶嶅悎涓夊眰鍥哄寲瀛樺偍锛夈€?
 * 鏃堕棿/杩囨护/鍒嗙粍/鍚岀幆姣斾负鏌ヨ鏃跺弬鏁帮紝涓嶈繘鎸囨爣瀹氫箟銆?
 */
@Data
@TableName("metric")
public class MetricEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 指标名（同一数据源内唯一） */
    private String name;

    /** 指标所属数据源（引用型指标沿引用链继承） */
    private Long datasourceId;

    private String label;

    private String description;

    /** SIMPLE / RATIO / DERIVED */
    private String metricType;

    /** SIMPLE/RATIO锛氭墍灞炴ā鍨?*/
    private Long modelId;

    /** SIMPLE锛氬紩鐢ㄥ害閲忓悕 */
    private String measureName;

    /** RATIO锛氬垎瀛愬害閲忓悕 */
    private String numeratorMeasure;

    /** RATIO锛氬垎姣嶅害閲忓悕锛堟柊鐗堣涔夛細寮曠敤鎸囨爣鍚嶏紱鏃х増鍏煎锛氭ā鍨嬪唴搴﹂噺鍚嶏級 */
    private String denominatorMeasure;

    /** RATIO锛氬垎瀛愬彛寰勭瓫閫夊櫒锛圝SON 鏁扮粍锛屼綔鐢ㄤ簬鍒嗗瓙鎸囨爣搴曞眰搴﹂噺锛?*/
    private String numeratorFilters;

    /** RATIO锛氬垎姣嶅彛寰勭瓫閫夊櫒锛圝SON 鏁扮粍锛屼綔鐢ㄤ簬鍒嗘瘝鎸囨爣搴曞眰搴﹂噺锛?*/
    private String denominatorFilters;

    /** DERIVED锛氳〃杈惧紡锛堝紩鐢ㄥ叾瀹冩寚鏍囧悕 + 鍥涘垯杩愮畻锛?*/
    private String expression;

    /** 鎸囨爣绾х瓫閫夊櫒锛堝彛寰勫浐鍖栵紝JSON 鏁扮粍: [{"dim":"status","op":"=","value":"refunded"}]锛?*/
    private String metricFilters;

    /** DERIVED锛氬紩鐢ㄦ寚鏍囧悕鍒楄〃锛堥€楀彿鍒嗛殧锛屼繚瀛樻椂鏍￠獙鏃犵幆锛?*/
    private String refMetricNames;

    private String owner;

    private String tags;

    private Integer enabled;

    private Integer version;
    /** 允许查询的维度（JSON 数组；空 = 全部） */
    private String allowedDimensions;
    /** 指标时间维度（覆盖模型默认时间维度） */
    private String metricTimeDim;
    private String unit;
    /** NUMBER / PERCENT / CURRENCY */
    private String format;
    private Integer decimalScale;
    /** CUMULATIVE 累计方式：MTD/YTD/ROLLING */
    private String cumulativeType;
    private Integer cumulativeWindow;
    /** CONVERSION 转化实体维度 */
    private String conversionEntity;
    /** CONVERSION 转化时间窗（天） */
    private Integer conversionWindowDays;
    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
