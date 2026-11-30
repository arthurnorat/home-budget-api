package com.homebudget.exception;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.catalina.Host;
import org.apache.catalina.Pipeline;
import org.apache.catalina.Valve;
import org.apache.catalina.core.StandardHost;
import org.apache.catalina.valves.ErrorReportValve;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.web.embedded.tomcat.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.handler.AbstractHandlerMapping;

// Errors produced outside GlobalExceptionHandler, so they also answer with an ApiError body
@Configuration
public class ErrorResponseConfig {

    // static: a BeanPostProcessor must exist before the beans it processes
    @Bean
    static BeanPostProcessor jsonCorsRejection(ObjectProvider<ObjectMapper> objectMapper) {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessBeforeInitialization(Object bean, String beanName) {
                // Every handler mapping checks CORS, including the one for unknown routes
                if (bean instanceof AbstractHandlerMapping mapping) {
                    mapping.setCorsProcessor(new JsonCorsProcessor(objectMapper));
                }
                return bean;
            }
        };
    }

    @Bean
    WebServerFactoryCustomizer<TomcatServletWebServerFactory> jsonTomcatErrorReports() {
        return factory -> factory.addContextCustomizers(context -> {
            Host host = (Host) context.getParent();
            // Spring Boot already added its own ErrorReportValve here; two would race to write the body
            Pipeline pipeline = host.getPipeline();
            for (Valve valve : pipeline.getValves()) {
                if (valve instanceof ErrorReportValve) {
                    pipeline.removeValve(valve);
                }
            }
            pipeline.addValve(new JsonErrorReportValve());
            // Otherwise the host adds the default HTML valve again when it starts
            ((StandardHost) host).setErrorReportValveClass(JsonErrorReportValve.class.getName());
        });
    }
}
