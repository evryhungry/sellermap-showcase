package sellermap.showcase;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;
import sellermap.showcase.dmstats.JvmTimeZone;

@SpringBootApplication
@EnableScheduling
public class ShowcaseApplication {

    public static void main(String[] args) {
        JvmTimeZone.pinToKst();
        SpringApplication.run(ShowcaseApplication.class, args);
    }
}
