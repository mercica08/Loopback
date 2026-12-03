package com.loopback.model;

/** A locality (e.g. Adyar) and the wider zone it belongs to (e.g. SOUTH). */
public record Area(int id, String name, String zone) {
}
