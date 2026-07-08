package com.natsu.lightbox.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Data;

@Data
@TableName("note_revision")
public class NoteRevisionEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    @TableField("note_id")
    private Long noteId;

    @TableField("user_id")
    private Long userId;

    @TableField("version_no")
    private Integer versionNo;

    private String title;

    @TableField("content_md")
    private String contentMd;

    @TableField("content_plain")
    private String contentPlain;

    @TableField("folder_id")
    private Long folderId;

    @TableField("parent_id")
    private Long parentId;

    @TableField("sort_order")
    private Integer sortOrder;

    @TableField("is_pinned")
    private Boolean pinned;

    @TableField("created_at")
    private LocalDateTime createdAt;
}
