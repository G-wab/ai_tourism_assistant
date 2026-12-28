package org.example.traveljavaserver.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.example.traveljavaserver.entity.TripPlan;

@Mapper
public interface TripPlanMapper extends BaseMapper<TripPlan> {
}