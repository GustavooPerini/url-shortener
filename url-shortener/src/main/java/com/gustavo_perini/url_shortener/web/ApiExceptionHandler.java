package com.gustavo_perini.url_shortener.web;

import com.gustavo_perini.url_shortener.click.InvalidClickStatsQueryException;
import com.gustavo_perini.url_shortener.shortlink.CustomAliasAlreadyExistsException;
import com.gustavo_perini.url_shortener.shortlink.InvalidCustomAliasException;
import com.gustavo_perini.url_shortener.shortlink.InvalidDestinationUrlException;
import com.gustavo_perini.url_shortener.shortlink.InvalidExpirationTimeException;
import com.gustavo_perini.url_shortener.shortlink.ShortLinkExpiredException;
import com.gustavo_perini.url_shortener.shortlink.ShortLinkNotFoundException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {

	@ExceptionHandler(InvalidDestinationUrlException.class)
	ProblemDetail handleInvalidDestinationUrl(InvalidDestinationUrlException ex) {
		return problemDetail(HttpStatus.BAD_REQUEST, "Invalid Destination URL", ex.getMessage());
	}

	@ExceptionHandler(InvalidCustomAliasException.class)
	ProblemDetail handleInvalidCustomAlias(InvalidCustomAliasException ex) {
		return problemDetail(HttpStatus.BAD_REQUEST, "Invalid Custom Alias", ex.getMessage());
	}

	@ExceptionHandler(InvalidExpirationTimeException.class)
	ProblemDetail handleInvalidExpirationTime(InvalidExpirationTimeException ex) {
		return problemDetail(HttpStatus.BAD_REQUEST, "Invalid Expiration Time", ex.getMessage());
	}

	@ExceptionHandler(InvalidClickStatsQueryException.class)
	ProblemDetail handleInvalidClickStatsQuery(InvalidClickStatsQueryException ex) {
		return problemDetail(HttpStatus.BAD_REQUEST, "Invalid Click Stats Query", ex.getMessage());
	}

	@ExceptionHandler(CustomAliasAlreadyExistsException.class)
	ProblemDetail handleCustomAliasAlreadyExists(CustomAliasAlreadyExistsException ex) {
		return problemDetail(HttpStatus.CONFLICT, "Custom Alias Already Exists", ex.getMessage());
	}

	@ExceptionHandler(ShortLinkNotFoundException.class)
	ProblemDetail handleShortLinkNotFound(ShortLinkNotFoundException ex) {
		return problemDetail(HttpStatus.NOT_FOUND, "Short Link Not Found", ex.getMessage());
	}

	@ExceptionHandler(ShortLinkExpiredException.class)
	ProblemDetail handleShortLinkExpired(ShortLinkExpiredException ex) {
		return problemDetail(HttpStatus.GONE, "Short Link Expired", ex.getMessage());
	}

	private static ProblemDetail problemDetail(HttpStatus status, String title, String detail) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
		problem.setTitle(title);
		return problem;
	}

}
