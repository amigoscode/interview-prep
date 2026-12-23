package com.amigoscode.tenancy.service;

/**
 * One reason an application cannot be sent: the field at fault and a message for the letting agent.
 */
public record Problem(String field, String message) { }
