package AI_Driven.Resume.Analyzer;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

// In-memory database and no background sync, so the test never touches ./data or the network.
@SpringBootTest(properties = {
	"spring.datasource.url=jdbc:h2:mem:context-load",
	"sync.enabled=false"})
class AnalyzerApplicationTests {

	@Test
	void contextLoads() {
	}

}
