package com.example.regulationsservice.dto;

public class ReviewRewardDto {

    private long points;

    public ReviewRewardDto() {
    }

    public ReviewRewardDto(long points) {
        this.points = points;
    }

    public long getPoints() {
        return points;
    }

    public void setPoints(long points) {
        this.points = points;
    }
}
