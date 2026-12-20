package be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.controller.JenaModelHttpMessageConverter;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.converter.HttpMessageConverters;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** */
@Configuration
@Import(SecurityConfig.class)
public class WebConfig implements WebMvcConfigurer {
  /**
   * Registreert de {@link JenaModelHttpMessageConverter} als custom converter voor Jena
   * Model-objecten.
   */
  @Override
  public void configureMessageConverters(HttpMessageConverters.ServerBuilder builder) {
    builder.addCustomConverter(new JenaModelHttpMessageConverter());
  }
}
