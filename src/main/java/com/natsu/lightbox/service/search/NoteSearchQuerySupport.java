package com.natsu.lightbox.service.search;

import com.natsu.lightbox.common.TextUtils;
import com.natsu.lightbox.service.ai.AiSearchReference;
import com.natsu.lightbox.vo.NoteSearchResponse;
import java.util.List;
import org.springframework.data.domain.Pageable;
import org.springframework.data.elasticsearch.client.elc.NativeQuery;
import org.springframework.data.elasticsearch.client.elc.NativeQueryBuilder;
import org.springframework.data.elasticsearch.core.SearchHit;
import org.springframework.data.elasticsearch.core.query.HighlightQuery;
import org.springframework.data.elasticsearch.core.query.highlight.Highlight;
import org.springframework.data.elasticsearch.core.query.highlight.HighlightField;
import org.springframework.data.elasticsearch.core.query.highlight.HighlightFieldParameters;
import org.springframework.stereotype.Component;

@Component
public class NoteSearchQuerySupport {

    public NativeQuery buildSearchQuery(String keyword, Long userId, Pageable pageable) {
        return new NativeQueryBuilder()
            .withQuery(q -> q.functionScore(fs -> fs
                .query(fq -> fq.bool(b -> b
                    .must(m -> m.multiMatch(mm -> mm
                        .query(keyword)
                        .fields("title^3", "content_plain")))
                    .filter(f -> f.term(t -> t.field("userId").value(userId)))))
                .functions(
                    co.elastic.clients.elasticsearch._types.query_dsl.FunctionScore.of(fn -> fn
                        .filter(ff -> ff.term(t -> t.field("is_pinned").value(true)))
                        .weight(1.5)))
                .scoreMode(co.elastic.clients.elasticsearch._types.query_dsl.FunctionScoreMode.Sum)
                .boostMode(co.elastic.clients.elasticsearch._types.query_dsl.FunctionBoostMode.Multiply)))
            .withPageable(pageable)
            .withHighlightQuery(buildHighlightQuery())
            .build();
    }

    public HighlightQuery buildHighlightQuery() {
        HighlightFieldParameters parameters = HighlightFieldParameters.builder()
            .withPreTags("<em>")
            .withPostTags("</em>")
            .withNumberOfFragments(1)
            .withFragmentSize(120)
            .build();
        Highlight highlight = new Highlight(List.of(
            new HighlightField("title", parameters),
            new HighlightField("content_plain", parameters)
        ));
        return new HighlightQuery(highlight, NoteDocument.class);
    }

    public NoteSearchResponse toResponse(SearchHit<NoteDocument> hit) {
        NoteDocument document = hit.getContent();
        List<String> titleHighlights = hit.getHighlightField("title");
        List<String> contentHighlights = hit.getHighlightField("content_plain");
        String title = titleHighlights != null && !titleHighlights.isEmpty()
            ? titleHighlights.get(0)
            : document.getTitle();
        String highlight = contentHighlights != null && !contentHighlights.isEmpty()
            ? contentHighlights.get(0)
            : document.getContentPlain();

        return NoteSearchResponse.builder()
            .noteId(document.getNoteId())
            .title(title)
            .highlight(highlight)
            .build();
    }

    public AiSearchReference toAiReference(SearchHit<NoteDocument> hit) {
        NoteDocument document = hit.getContent();
        List<String> contentHighlights = hit.getHighlightField("content_plain");
        String excerpt = contentHighlights != null && !contentHighlights.isEmpty()
            ? stripHighlightTags(contentHighlights.get(0))
            : TextUtils.summarize(document.getContentPlain(), 160);

        return new AiSearchReference(
            document.getNoteId(),
            document.getTitle(),
            excerpt
        );
    }

    public String stripHighlightTags(String value) {
        return value.replace("<em>", "").replace("</em>", "");
    }
}
