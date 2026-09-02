package com.ledgerline.api;

import jakarta.validation.constraints.NotBlank;

public record CancelRequest(@NotBlank String reason) {
}
