package com.edumerge.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.edumerge.entity.EssaySubmission;
import org.apache.ibatis.annotations.Mapper;

/**
 * 主观题批改记录 Mapper
 */
@Mapper
public interface EssaySubmissionMapper extends BaseMapper<EssaySubmission> {
}
