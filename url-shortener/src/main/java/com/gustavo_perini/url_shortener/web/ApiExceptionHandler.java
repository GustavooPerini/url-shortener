package com.gustavo_perini.url_shortener.web;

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
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, ex.getMessage());
		problem.setTitle("Invalid Destination URL");
		return problem;
	}

	@ExceptionHandler(InvalidCustomAliasException.class)
	ProblemDetail handleInvalidCustomAlias(InvalidCustomAliasException ex) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, ex.getMessage());
		problem.setTitle("Invalid Custom Alias");
		return problem;
	}

	@ExceptionHandler(InvalidExpirationTimeException.class)
	ProblemDetail handleInvalidExpirationTime(InvalidExpirationTimeException ex) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, ex.getMessage());
		problem.setTitle("Invalid Expiration Time");
		return problem;
	}

	@ExceptionHandler(CustomAliasAlreadyExistsException.class)
	ProblemDetail handleCustomAliasAlreadyExists(CustomAliasAlreadyExistsException ex) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, ex.getMessage());
		problem.setTitle("Custom Alias Already Exists");
		return problem;
	}

	@ExceptionHandler(ShortLinkNotFoundException.class)
	ProblemDetail handleShortLinkNotFound(ShortLinkNotFoundException ex) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, ex.getMessage());
		problem.setTitle("Short Link Not Found");
		return problem;
	}

	@ExceptionHandler(ShortLinkExpiredException.class)
	ProblemDetail handleShortLinkExpired(ShortLinkExpiredException ex) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.GONE, ex.getMessage());
		problem.setTitle("Short Link Expired");
		return problem;
	}

}
