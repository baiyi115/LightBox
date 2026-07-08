package com.natsu.lightbox.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

@Data
@TableName("note_tag")
public class NoteTagEntity {

    @TableField("note_id")
    private Long noteId;

    @TableField("tag_id")
    private Long tagId;
}

