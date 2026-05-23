package AI_Driven.Resume.Analyzer;


import lombok.Data;

@Data
    public class AnalysisRequest {
    private String resumeText;
    private String jobDescription;

    // 1. Getter for resumeText
    public String getResumeText() {
        return resumeText;
    }

    // 2. Setter for resumeText
    public void setResumeText(String resumeText) {
        this.resumeText = resumeText;
    }

    // 3. Getter for jobDescription (This is the one your error mentions!)
    public String getJobDescription() {
        return jobDescription;
    }

    // 4. Setter for jobDescription
    public void setJobDescription(String jobDescription) {
        this.jobDescription = jobDescription;
    }
}
