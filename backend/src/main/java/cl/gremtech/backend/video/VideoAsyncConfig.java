package cl.gremtech.backend.video;

import java.util.concurrent.Executors;

import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.support.TaskExecutorAdapter;
import org.springframework.web.servlet.config.annotation.AsyncSupportConfigurer;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Cada persona que mira el video ocupa una respuesta abierta mientras dure: con hilos virtuales,
 * decenas de teléfonos no agotan el grupo de hilos del servidor. Sin límite de tiempo: la
 * transmisión termina sola cuando la cámara deja de mandar cuadros o el teléfono se va.
 */
@Configuration
public class VideoAsyncConfig implements WebMvcConfigurer {

    @Override
    public void configureAsyncSupport(AsyncSupportConfigurer configurer) {
        configurer.setTaskExecutor(new TaskExecutorAdapter(Executors.newVirtualThreadPerTaskExecutor()));
        configurer.setDefaultTimeout(-1);
    }
}
