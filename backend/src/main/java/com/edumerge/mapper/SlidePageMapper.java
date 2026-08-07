package com.edumerge.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.edumerge.entity.SlidePage;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface SlidePageMapper extends BaseMapper<SlidePage> {

    /**
     * 幂等写入页: 依赖唯一键 uk_slide_page(slide_id, page_index, deleted) 做 upsert。
     * 解决并发生成重复 INSERT 与 regeneratePages"先删后插"非原子(崩溃丢页)问题;
     * 重写旧行时物理覆盖, 不再产生 deleted=1 残行。
     */
    @Insert("INSERT INTO slide_pages (slide_id, page_index, page_title, html_content, anim_markers, status, error_msg, deleted, created_at, updated_at) "
            + "VALUES (#{page.slideId}, #{page.pageIndex}, #{page.pageTitle}, #{page.htmlContent}, #{page.animMarkers}, 'COMPLETE', NULL, 0, NOW(), NOW()) "
            + "ON DUPLICATE KEY UPDATE page_title = VALUES(page_title), html_content = VALUES(html_content), "
            + "anim_markers = VALUES(anim_markers), status = 'COMPLETE', error_msg = NULL, deleted = 0, updated_at = NOW()")
    int upsertPage(@Param("page") SlidePage page);
}
