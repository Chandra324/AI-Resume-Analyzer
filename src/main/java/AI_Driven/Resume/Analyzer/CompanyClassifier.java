package AI_Driven.Resume.Analyzer;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Heuristic company-type tag so results can be filtered: GCC, MNC, Services, Product, Startup, Staffing, Other.
 * It is a best-effort label from the company name (no company database is available), not a fact.
 */
public final class CompanyClassifier {
    private CompanyClassifier() {}

    private static final Pattern STAFFING = Pattern.compile(
        "staffing|recruit|manpower|placement|talent|hiring solutions|human resources|\\bhr\\b|consultancy|consultants|resourcing|headhunt|jobs? (portal|consult)", Pattern.CASE_INSENSITIVE);

    private static final Pattern SERVICES = Pattern.compile(
        "infosys|\\btcs\\b|tata consultancy|wipro|\\bhcl|cognizant|capgemini|accenture|tech mahindra|ltimindtree|\\blti\\b|mindtree|mphasis|hexaware|persistent systems|coforge|genpact|\\bepam\\b|nagarro|globallogic|virtusa|cyient|zensar|birlasoft|sonata|thoughtworks|deloitte|kpmg|\\bey\\b|ernst|pwc|pricewaterhouse|\\bdxc\\b|ntt data|\\batos\\b|kyndryl|tietoevry|unisys|\\bcgi\\b|conduent|mastek|happiest minds|\\bust\\b|sasken|kellton|igate|syntel|l&t technology|ltts|tata elxsi|hinduja|firstsource|exl\\b|wns\\b|concentrix|teleperformance|ness digital|apexon|publicis sapient|sapient|ibm consulting|slk|nucleus software|3i infotech|r systems|quess|tek ?systems|datamatics|ltim", Pattern.CASE_INSENSITIVE);

    private static final Pattern GCC = Pattern.compile(
        "global capability|\\bgcc\\b|global technology|global tech\\b|global solution|global delivery|global business services|technology cent(er|re)|tech cent(er|re)|development cent(er|re)|engineering cent(er|re)|innovation cent(er|re)|india cent(er|re)|global services|global in-house|captive|goldman sachs|jpmorgan|jp morgan|morgan stanley|wells fargo|\\bciti\\b|citibank|barclays|\\bhsbc|deutsche bank|\\bubs\\b|\\bbny\\b|state street|american express|mastercard|\\bvisa\\b|walmart|target\\b|lowe'?s|home depot|albertsons|kroger|7-eleven|\\bford\\b|general motors|\\bgm\\b|bosch|siemens|philips|honeywell|schneider|\\babb\\b|\\bge \\b|caterpillar|cummins|john deere|medtronic|abbott|pfizer|novartis|roche|merck|astrazeneca|gsk|nasdaq|fidelity|vanguard|schwab|blackrock|northern trust|capital one|discover|synchrony|paypal|equifax|experian|transunion|lloyds|natwest|standard chartered|anz\\b|commonwealth bank|nab\\b|westpac|bank of america|bofa|pnc|truist|\\bubs\\b|credit suisse|nomura|\\bmufg|sumitomo|mizuho|societe generale|bnp|\\bing\\b|rabobank|abn amro|allianz|axa|zurich|swiss re|munich re|prudential|metlife|aviva|manulife|sun life|cigna|unitedhealth|optum|elevance|anthem|humana|cvs|kaiser|abbvie|bayer|basf|bmw|mercedes|volkswagen|audi|porsche|toyota|honda|nissan|hyundai|\\bkia\\b|continental|zf\\b|aptiv|valeo|denso|lenovo|\\bdell\\b|\\bhp\\b|hewlett|\\bhpe\\b|cisco|intel\\b|qualcomm|nvidia|\\bamd\\b|micron|texas instruments|western digital|seagate|applied materials|lam research|kla\\b|broadcom|marvell|synopsys|cadence|ansys|autodesk|\\bsap\\b|\\boracle\\b|servicenow|workday|salesforce|vmware|adobe|intuit|uber|lyft|airbnb|booking|expedia|agoda|tripadvisor|sabre|amadeus|netflix|spotify|disney|warner|sony|samsung|\\blg\\b|panasonic|toshiba|hitachi|fujitsu|\\bnec\\b|ericsson|nokia|motorola|zebra|xerox|\\bhoneywell", Pattern.CASE_INSENSITIVE);

    private static final Pattern MNC = Pattern.compile(
        "microsoft|google|alphabet|amazon|\\baws\\b|meta\\b|facebook|apple\\b|tesla|\\bibm\\b|stripe|databricks|snowflake|okta|twilio|datadog|atlassian|zscaler|mongodb|elastic|gitlab|cloudflare|palo alto|fortinet|crowdstrike|splunk|netapp|pure storage|rubrik|nutanix|dropbox|docusign|zoom\\b|slack|shopify|square|block\\b|coinbase|robinhood|openai|anthropic", Pattern.CASE_INSENSITIVE);

    private static final List<String> INDIAN_STARTUPS = List.of(
        "groww", "meesho", "zeta", "sarvam", "apna", "pocket fm", "paytm", "inmobi", "highradius", "mindtickle", "razorpay",
        "phonepe", "cred", "swiggy", "zomato", "zepto", "flipkart", "myntra", "ola", "freshworks", "zoho", "postman", "browserstack",
        "chargebee", "clevertap", "whatfix", "leadsquared", "darwinbox", "keka", "slice", "jupiter", "fi money", "unacademy",
        "byju", "vedantu", "upgrad", "scaler", "lenskart", "nykaa", "cars24", "spinny", "dream11", "mpl", "sharechat", "koo",
        "dunzo", "blinkit", "bigbasket", "urban company", "rapido", "porter", "delhivery", "shiprocket", "pharmeasy", "practo",
        "innovaccer", "sprinklr", "icertis", "hasura", "atlan", "sprinto", "juspay", "setu", "m2p", "perfios", "signzy",
        "bharatpe", "navi", "smallcase", "upstox", "zerodha", "coindcx", "coinswitch", "khatabook", "okcredit", "moengage",
        "webengage", "gupshup", "exotel", "haptik", "yellow.ai", "uniphore", "contentstack", "bloomreach");

    public static String classify(String company, String source) {
        if ("linkedin-post".equals(source)) return "Hiring post";
        String c = company == null ? "" : company.trim();
        if (c.isEmpty()) return "Other";
        String lower = c.toLowerCase();

        if (STAFFING.matcher(c).find()) return "Staffing";
        if (SERVICES.matcher(c).find()) return "Services";
        if (GCC.matcher(c).find())      return "GCC";
        for (String s : INDIAN_STARTUPS) if (lower.contains(s)) return "Startup";
        if (MNC.matcher(c).find())      return "MNC";
        // Company-board sources (Greenhouse/Lever/Ashby/…) are product companies by nature.
        if ("career-portal".equals(source)) return "Product";
        // Small or unknown names from job boards: don't hide them, just say so.
        return "Other";
    }
}
