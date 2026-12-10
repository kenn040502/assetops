package com.portfolio.assetops.common;

import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;

/**
 * Renders the shared error page for exceptions escaping server-rendered controllers.
 * Access-denied errors are intentionally not handled here: Spring Security translates them
 * into a 403 rendered by the same {@code error} template.
 */
@Order(Ordered.LOWEST_PRECEDENCE)
@ControllerAdvice(annotations = Controller.class)
public class WebExceptionHandler {

    @ExceptionHandler(NotFoundException.class)
    String notFound(NotFoundException e, Model model, HttpServletResponse response) {
        return errorView(HttpStatus.NOT_FOUND, e.getMessage(), model, response);
    }

    /** Reached only for invalid query input (e.g. page size over 100); forms handle their own rule errors. */
    @ExceptionHandler(BusinessRuleException.class)
    String badRequest(BusinessRuleException e, Model model, HttpServletResponse response) {
        String message = e.getField() == null ? e.getMessage() : e.getField() + " " + e.getMessage();
        return errorView(HttpStatus.BAD_REQUEST, message, model, response);
    }

    @ExceptionHandler({ConflictException.class})
    String conflict(ConflictException e, Model model, HttpServletResponse response) {
        return errorView(HttpStatus.CONFLICT, e.getMessage(), model, response);
    }

    @ExceptionHandler({ObjectOptimisticLockingFailureException.class, PessimisticLockingFailureException.class})
    String staleVersion(Model model, HttpServletResponse response) {
        return errorView(HttpStatus.CONFLICT,
                "This record was changed by someone else while you were editing it. Go back, reload and try again.",
                model, response);
    }

    private static String errorView(HttpStatus status, String message, Model model, HttpServletResponse response) {
        response.setStatus(status.value());
        model.addAttribute("status", status.value());
        model.addAttribute("error", status.getReasonPhrase());
        model.addAttribute("message", message);
        return "error";
    }
}
