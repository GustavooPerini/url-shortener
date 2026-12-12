package com.gustavo_perini.url_shortener.click;

public enum ClickStatsGranularity {

	HOUR("hour"),
	DAY("day");

	private final String postgresTruncUnit;

	ClickStatsGranularity(String postgresTruncUnit) {
		this.postgresTruncUnit = postgresTruncUnit;
	}

	public String postgresTruncUnit() {
		return postgresTruncUnit;
	}

}
