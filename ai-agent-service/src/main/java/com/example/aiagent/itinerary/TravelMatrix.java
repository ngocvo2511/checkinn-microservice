package com.example.aiagent.itinerary;

/** Row is the origin, column the destination; node 0 is the base. */
public record TravelMatrix(int[][] minutes, double[][] kilometers, boolean[][] estimated) {
}
