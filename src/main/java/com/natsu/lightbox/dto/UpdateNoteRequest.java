package com.natsu.lightbox.dto;

import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
public class UpdateNoteRequest extends CreateNoteRequest {

    private Long expectedVersion;
}
