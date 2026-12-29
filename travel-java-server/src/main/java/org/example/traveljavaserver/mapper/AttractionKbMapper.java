package org.example.traveljavaserver.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import org.example.traveljavaserver.entity.AttractionKb;

import java.util.List;

@Mapper
public interface AttractionKbMapper extends BaseMapper<AttractionKb> {

    /**
     * 简易 RAG 检索：城市 + 关键词模糊匹配名称/标签/描述/分类
     * （分类列不能省：“美食”“景点”这类词只存在于 category 中）
     */
    @Select("""
            SELECT * FROM attraction_kb
            WHERE city = #{city}
              AND (name LIKE '%' || #{keyword} || '%'
                   OR tags LIKE '%' || #{keyword} || '%'
                   OR description LIKE '%' || #{keyword} || '%'
                   OR category LIKE '%' || #{keyword} || '%')
            ORDER BY rating DESC
            LIMIT #{limit}
            """)
    List<AttractionKb> searchByCityAndKeyword(String city, String keyword, int limit);

    /**
     * 不限定城市的关键词模糊检索（用于无法识别城市时的关键词路召回）
     */
    @Select("""
            SELECT * FROM attraction_kb
            WHERE name LIKE '%' || #{keyword} || '%'
               OR tags LIKE '%' || #{keyword} || '%'
               OR description LIKE '%' || #{keyword} || '%'
               OR category LIKE '%' || #{keyword} || '%'
            ORDER BY rating DESC
            LIMIT #{limit}
            """)
    List<AttractionKb> searchByKeyword(String keyword, int limit);

    /**
     * 只按城市取所有景点（用于城市概览）
     */
    @Select("SELECT * FROM attraction_kb WHERE city = #{city} ORDER BY rating DESC LIMIT #{limit}")
    List<AttractionKb> listByCity(String city, int limit);
}