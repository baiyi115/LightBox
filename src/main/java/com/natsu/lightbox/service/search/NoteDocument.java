package com.natsu.lightbox.service.search;

import java.time.LocalDateTime;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.elasticsearch.annotations.DateFormat;
import org.springframework.data.elasticsearch.annotations.Document;
import org.springframework.data.elasticsearch.annotations.Field;
import org.springframework.data.elasticsearch.annotations.FieldType;
import org.springframework.data.elasticsearch.annotations.Setting;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
@Document(indexName = "lightbox_note")
@Setting(settingPath = "/elasticsearch/note-settings.json")
public class NoteDocument {

    @Id
    private String id;

    @Field(type = FieldType.Long)
    private Long noteId;

    @Field(type = FieldType.Long)
    private Long userId;

    @Field(type = FieldType.Text, analyzer = "ik_max_word", searchAnalyzer = "ik_smart")
    private String title;

    @Field(type = FieldType.Text, name = "content_plain", analyzer = "ik_max_word", searchAnalyzer = "ik_smart")
    private String contentPlain;

    @Field(type = FieldType.Long)
    private Long folderId;

    @Field(type = FieldType.Boolean, name = "is_pinned")
    private Boolean pinned;

    @Field(type = FieldType.Date, format = DateFormat.date_hour_minute_second)
    private LocalDateTime updatedAt;
}

