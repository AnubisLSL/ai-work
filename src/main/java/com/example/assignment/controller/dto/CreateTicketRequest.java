package com.example.assignment.controller.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CreateTicketRequest(@NotBlank @Size(max = 120) String title,
                                  @NotBlank @Size(max = 2000) String description,
                                  String priority) { }
