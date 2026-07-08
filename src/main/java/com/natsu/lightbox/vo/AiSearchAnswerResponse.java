package com.natsu.lightbox.vo;

import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AiSearchAnswerResponse {

    private String question;
    private String answer;
    private List<AiSearchReferenceResponse> references;
}
