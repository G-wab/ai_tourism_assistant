package org.example.traveljavaserver.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("trip_plan")
public class TripPlan {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String planId;
    private String city;
    private Integer days;
    private Double budget;
    private Double totalBudget;
    /** LLM 返回的完整结构化 JSON */
    private String planJson;
    /** 换行分隔的多条提示 */
    private String tips;
    /** 换行分隔的多条注意 */
    private String warnings;
    private String userId;
    private LocalDateTime createdAt;
}