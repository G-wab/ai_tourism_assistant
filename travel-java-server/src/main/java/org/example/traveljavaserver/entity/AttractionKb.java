package org.example.traveljavaserver.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;

import java.math.BigDecimal;

@Data
@TableName("attraction_kb")
public class AttractionKb {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String city;
    private String name;
    /** 景点 / 美食 / 交通 / 住宿 */
    private String category;
    private String description;
    /** 逗号分隔关键词，用于简易检索 */
    private String tags;
    private BigDecimal rating;
    /** 阿里云百炼 Embedding 向量，JSON 数组文本存储；不参与工具/接口 JSON 序列化 */
    @JsonIgnore
    private String embedding;
}