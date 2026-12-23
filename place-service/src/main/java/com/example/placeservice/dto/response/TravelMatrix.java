package com.example.placeservice.dto.response;

import com.example.placeservice.dto.osrm.Coordinate;

import java.util.List;

/** Row is the origin, column the destination. */
public record TravelMatrix(int[][] minutes, double[][] kilometers, boolean[][] estimated) {

    public record Request(List<Coordinate> points) {
    }
}
