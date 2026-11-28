package com.example.assignment.service;

public class InvalidAiIntentException extends RuntimeException {
    public InvalidAiIntentException() { super("AI returned an unsupported or invalid action"); }
}
