package com.arthenica.differentic.metrics;

import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.Filter;
import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.WriteListener;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;
import java.io.IOException;
import java.util.Set;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.HandlerMapping;

@Configuration(proxyBeanMethods = false)
class ResponseSizeConfiguration {
    private static final Set<String> ROUTES = Set.of("/compare", "/comparisons", "/comparisons/{comparisonId}/pages");

    /** Count Jackson's UTF-8 writes before container compression, without buffering the representation. */
    @Bean
    Filter comparisonResponseSize(MeterRegistry registry) {
        return (req, res, chain) -> {
            HttpServletRequest request = (HttpServletRequest) req;
            if (!request.getRequestURI().startsWith(request.getContextPath() + "/compar")) {
                chain.doFilter(req, res);
                return;
            }
            CountingResponse response = new CountingResponse((HttpServletResponse) res);
            chain.doFilter(req, response);
            Object route = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
            if (route instanceof String template && ROUTES.contains(template)) {
                registry.summary("differentic.response.bytes", "route", template,
                        "outcome", response.getStatus() < 400 ? "success" : "failure").record(response.bytes);
            }
        };
    }

    private static class CountingResponse extends HttpServletResponseWrapper {
        private long bytes;
        private ServletOutputStream stream;

        CountingResponse(HttpServletResponse response) {
            super(response);
        }

        @Override
        public ServletOutputStream getOutputStream() throws IOException {
            if (stream != null) {
                return stream;
            }
            ServletOutputStream delegate = super.getOutputStream();
            stream = new ServletOutputStream() {
                @Override
                public void write(int b) throws IOException {
                    delegate.write(b);
                    bytes++;
                }

                @Override
                public void write(byte[] b, int off, int len) throws IOException {
                    delegate.write(b, off, len);
                    bytes += len;
                }

                @Override
                public void flush() throws IOException {
                    delegate.flush();
                }

                @Override
                public void close() throws IOException {
                    delegate.close();
                }

                @Override
                public boolean isReady() {
                    return delegate.isReady();
                }

                @Override
                public void setWriteListener(WriteListener listener) {
                    delegate.setWriteListener(listener);
                }
            };
            return stream;
        }

        @Override
        public void reset() {
            super.reset();
            stream = null;
            bytes = 0;
        }

        @Override
        public void resetBuffer() {
            super.resetBuffer();
            bytes = 0;
        }
    }
}
