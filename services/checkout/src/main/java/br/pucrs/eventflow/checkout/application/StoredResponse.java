package br.pucrs.eventflow.checkout.application;

/**
 * The original response of an idempotent request, replayed to its repetitions (US-28, design D6).
 *
 * @param status the HTTP status
 * @param body the JSON body
 */
public record StoredResponse(int status, String body) {}
