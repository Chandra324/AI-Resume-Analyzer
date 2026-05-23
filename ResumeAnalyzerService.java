package AI_Driven.Resume.Analyzer;


import org.springframework.ai.chat.client.ChatClient;
import org.springframework.stereotype.Service;

@Service
public class ResumeAnalyzerService {

    private final ChatClient chatClient;

    public ResumeAnalyzerService(ChatClient.Builder builder) {
        this.chatClient = builder.build();
    }

    public String analyzeResume(String resumeText, String jobDescription) {
        return chatClient.prompt()
            .user(u -> u.text("""
                You are an ATS (Applicant Tracking System) expert analyst.
                Compare the Resume against the Job Description below.
                Respond in EXACTLY this format with these exact section headers:

                # MATCH SCORE
                [Single number 0-100]%

                # MATCHED SKILLS
                [Comma-separated list of skills present in BOTH the resume AND job description]

                # MISSING SKILLS
                [Comma-separated list of skills required by job description but NOT in the resume]

                # ANALYSIS
                [2-3 sentence summary of the overall fit and top recommendation]

                RESUME:
                {resume}

                JOB DESCRIPTION:
                {jd}
                """)
                .param("resume", resumeText)
                .param("jd", jobDescription))
            .call()
            .content();
    }
}