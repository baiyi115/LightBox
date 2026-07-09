package com.natsu.lightbox.service.search;

import lombok.Builder;
import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.elasticsearch.annotations.Document;
import org.springframework.data.elasticsearch.annotations.Field;
import org.springframework.data.elasticsearch.annotations.FieldType;
import org.springframework.data.elasticsearch.annotations.Setting;

@Data
@Builder
@Document(indexName = "lightbox_note_chunk")
@Setting(settingPath = "/elasticsearch/chunk-settings.json")
public class NoteChunkDocument {

    @Id
    private String id;

    @Field(type = FieldType.Long)
    private Long noteId;

    @Field(type = FieldType.Long)
    private Long userId;

    @Field(type = FieldType.Integer)
    private Integer chunkIndex;

    @Field(type = FieldType.Text, analyzer = "ik_max_word", searchAnalyzer = "ik_smart")
    private String chunkText;

    private float[] embedding;
}
