package com.edumerge.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.edumerge.entity.LectureScene;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface LectureSceneMapper extends BaseMapper<LectureScene> {

    /** 幂等写入场景，并发重写最后者胜。 */
    @Insert("INSERT INTO lecture_scenes " +
            "(lecture_id, scene_no, title, role, template, duration_sec, visual_json, narration_json, source_refs_json, status, error_msg, deleted, created_at, updated_at) " +
            "VALUES (#{scene.lectureId}, #{scene.sceneNo}, #{scene.title}, #{scene.role}, #{scene.template}, " +
            "#{scene.durationSec}, #{scene.visualJson}, #{scene.narrationJson}, #{scene.sourceRefsJson}, " +
            "#{scene.status}, #{scene.errorMsg}, 0, NOW(), NOW()) " +
            "ON DUPLICATE KEY UPDATE title = VALUES(title), role = VALUES(role), template = VALUES(template), " +
            "duration_sec = VALUES(duration_sec), visual_json = VALUES(visual_json), " +
            "narration_json = VALUES(narration_json), source_refs_json = VALUES(source_refs_json), " +
            "status = VALUES(status), error_msg = VALUES(error_msg), deleted = 0, updated_at = NOW()")
    int upsertScene(@Param("scene") LectureScene scene);
}
