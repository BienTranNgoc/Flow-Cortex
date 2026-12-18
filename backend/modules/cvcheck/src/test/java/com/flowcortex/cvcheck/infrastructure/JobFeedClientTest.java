package com.flowcortex.cvcheck.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class JobFeedClientTest {

    private final JobFeedClient client = new JobFeedClient();

    @Test
    void bothProvidersShareOneTimeBudget() throws Exception {
        HttpClient http = mock(HttpClient.class);
        when(http.send(any(), any())).thenThrow(new IOException("down"));
        JobFeedClient limited = new JobFeedClient(http, "serp-key", "jsearch-key", Duration.ofSeconds(5));

        assertThat(limited.searchVietnamJobs("java developer", "Hanoi")).isEmpty();

        ArgumentCaptor<HttpRequest> requests = ArgumentCaptor.forClass(HttpRequest.class);
        verify(http, times(2)).send(requests.capture(), any());
        assertThat(requests.getAllValues()).allSatisfy(request ->
                assertThat(request.timeout().orElseThrow()).isLessThanOrEqualTo(Duration.ofSeconds(5)));
    }

    @Test
    void noRequestIsSentOnceTheBudgetIsUsedUp() throws Exception {
        HttpClient http = mock(HttpClient.class);
        JobFeedClient spent = new JobFeedClient(http, "serp-key", "jsearch-key", Duration.ZERO);

        assertThat(spent.searchVietnamJobs("java developer", "Hanoi")).isEmpty();

        verify(http, never()).send(any(), any());
    }

    @Test
    void normalizesVietnamLocations() {
        assertThat(JobFeedClient.normalizeVietnamLocation("TP. Hồ Chí Minh")).isEqualTo("Ho Chi Minh City, Vietnam");
        assertThat(JobFeedClient.normalizeVietnamLocation("Hà Nội")).isEqualTo("Hanoi, Vietnam");
        assertThat(JobFeedClient.normalizeVietnamLocation("Đà Nẵng")).isEqualTo("Da Nang, Vietnam");
        assertThat(JobFeedClient.normalizeVietnamLocation("")).isEqualTo("Vietnam");
    }

    @Test
    void parsesSerpApiVietnamJobs() {
        String body = """
                {
                  "jobs_results": [
                    {
                      "job_id": "serp-vn-1",
                      "title": "Software Engineer Intern",
                      "company_name": "VNG Corporation",
                      "location": "Ho Chi Minh City, Vietnam",
                      "via": "via VietnamWorks",
                      "schedule_type": "Internship",
                      "detected_extensions": {
                        "schedule_type": "Internship",
                        "salary": "8-12 triệu VND",
                        "work_from_home": false
                      },
                      "description": "Tham gia phát triển hệ thống backend Java tại TP.HCM.",
                      "apply_options": [
                        {"title": "Apply on VietnamWorks", "link": "https://www.vietnamworks.com/job/123"}
                      ]
                    }
                  ]
                }
                """;

        List<JobPosting> jobs = client.parseSerpApi(body);
        assertThat(jobs).hasSize(1);
        JobPosting job = jobs.getFirst();
        assertThat(job.source()).isEqualTo("VietnamWorks");
        assertThat(job.location()).isEqualTo("Ho Chi Minh City, Vietnam");
        assertThat(job.salary()).isEqualTo("8-12 triệu VND");
        assertThat(job.applyUrl()).isEqualTo("https://www.vietnamworks.com/job/123");
    }

    @Test
    void parsesJSearchVietnamJobsAndSkipsUnsafeUrls() {
        String body = """
                {
                  "data": [
                    {
                      "job_id": "js-vn-1",
                      "job_title": "Java Backend Developer",
                      "employer_name": "FPT Software",
                      "job_publisher": "TopCV",
                      "job_employment_type": "FULLTIME",
                      "job_apply_link": "https://www.topcv.vn/viec-lam/java-123",
                      "job_description": "<p>Develop Spring Boot services in Hanoi.</p>",
                      "job_is_remote": false,
                      "job_location": "Hanoi, VN",
                      "job_min_salary": 1500,
                      "job_max_salary": 2500,
                      "job_salary_currency": "USD",
                      "job_salary_period": "MONTH",
                      "job_posted_at_timestamp": 1764230400
                    },
                    {
                      "job_id": "js-bad",
                      "job_title": "Unsafe Job",
                      "employer_name": "BadCo",
                      "job_apply_link": "javascript:alert(1)"
                    }
                  ]
                }
                """;

        List<JobPosting> jobs = client.parseJSearch(body);
        assertThat(jobs).hasSize(1);
        JobPosting job = jobs.getFirst();
        assertThat(job.source()).isEqualTo("TopCV");
        assertThat(job.location()).isEqualTo("Hanoi, VN");
        assertThat(job.salary()).isEqualTo("1500 - 2500 USD/MONTH");
        assertThat(job.description()).isEqualTo("Develop Spring Boot services in Hanoi.");
        assertThat(job.applyUrl()).isEqualTo("https://www.topcv.vn/viec-lam/java-123");
    }

    @Test
    void configuredReflectsWhetherAnyKeyIsPresent() {
        assertThat(new JobFeedClient(null, null, null, Duration.ofSeconds(1)).configured()).isFalse();
        assertThat(new JobFeedClient(null, "serp", "", Duration.ofSeconds(1)).configured()).isTrue();
        assertThat(new JobFeedClient(null, "", "jsearch", Duration.ofSeconds(1)).configured()).isTrue();
        assertThat(new JobFeedClient("serp", "jsearch").configured()).isTrue();
    }

    @Test
    @SuppressWarnings("unchecked")
    void searchVietnamJobsRetriesSerpApiWithVietnamAndFallsBackToJSearch() throws Exception {
        HttpClient http = mock(HttpClient.class);
        HttpResponse<String> emptySerp = mock(HttpResponse.class);
        when(emptySerp.statusCode()).thenReturn(200);
        when(emptySerp.body()).thenReturn("{\"jobs_results\":[]}");

        HttpResponse<String> foundSerp = mock(HttpResponse.class);
        when(foundSerp.statusCode()).thenReturn(200);
        when(foundSerp.body()).thenReturn("""
                {"jobs_results":[{"title":"Java Dev","company_name":"VNG"}]}
                """);

        when(http.send(any(), any(HttpResponse.BodyHandler.class))).thenReturn(emptySerp, foundSerp);
        JobFeedClient serpOnly = new JobFeedClient(http, "serp-key", "", Duration.ofSeconds(10));
        List<JobPosting> retried = serpOnly.searchVietnamJobs("Java / Dev", "Hanoi");
        assertThat(retried).hasSize(1);
        verify(http, times(2)).send(any(), any());

        HttpClient httpFallback = mock(HttpClient.class);
        HttpResponse<String> errorResp = mock(HttpResponse.class);
        when(errorResp.statusCode()).thenReturn(500);
        HttpResponse<String> jsearchResp = mock(HttpResponse.class);
        when(jsearchResp.statusCode()).thenReturn(200);
        when(jsearchResp.body()).thenReturn("""
                {"data":[{"job_id":"j1","job_title":"React Dev","employer_name":"FPT","job_apply_link":"https://fpt.vn/1"}]}
                """);
        when(httpFallback.send(any(), any(HttpResponse.BodyHandler.class))).thenReturn(errorResp, jsearchResp);
        JobFeedClient both = new JobFeedClient(httpFallback, "serp-key", "jsearch-key", Duration.ofSeconds(30));
        assertThat(both.searchVietnamJobs(null, "Vietnam")).hasSize(1);

        JobFeedClient unconfigured = new JobFeedClient(httpFallback, "", "", Duration.ofSeconds(10));
        assertThat(unconfigured.searchVietnamJobs("Java", null)).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void searchVietnamJobsReturnsEmptyWhenSerpReturnsEmptyWithoutJSearchOrJSearchReturnsHttpError() throws Exception {
        HttpClient http = mock(HttpClient.class);
        HttpResponse<String> emptySerp = mock(HttpResponse.class);
        when(emptySerp.statusCode()).thenReturn(200);
        when(emptySerp.body()).thenReturn("{\"jobs_results\":[]}");
        when(http.send(any(), any(HttpResponse.BodyHandler.class))).thenReturn(emptySerp);

        JobFeedClient serpOnly = new JobFeedClient(http, "serp-key", "", Duration.ofSeconds(10));
        assertThat(serpOnly.searchVietnamJobs("Java", "Singapore")).isEmpty();

        HttpResponse<String> badStatus = mock(HttpResponse.class);
        when(badStatus.statusCode()).thenReturn(429);
        when(http.send(any(), any(HttpResponse.BodyHandler.class))).thenReturn(badStatus);
        JobFeedClient jsearchOnly = new JobFeedClient(http, "", "jsearch-key", Duration.ofSeconds(10));
        assertThat(jsearchOnly.searchVietnamJobs("Java", "HCM")).isEmpty();
    }

    @Test
    void normalizesAllLocationVariants() {
        assertThat(JobFeedClient.normalizeVietnamLocation(null)).isEqualTo("Vietnam");
        assertThat(JobFeedClient.normalizeVietnamLocation("Ho Chi Minh")).isEqualTo("Ho Chi Minh City, Vietnam");
        assertThat(JobFeedClient.normalizeVietnamLocation("HCM")).isEqualTo("Ho Chi Minh City, Vietnam");
        assertThat(JobFeedClient.normalizeVietnamLocation("Saigon")).isEqualTo("Ho Chi Minh City, Vietnam");
        assertThat(JobFeedClient.normalizeVietnamLocation("Sài Gòn")).isEqualTo("Ho Chi Minh City, Vietnam");
        assertThat(JobFeedClient.normalizeVietnamLocation("Ha Noi")).isEqualTo("Hanoi, Vietnam");
        assertThat(JobFeedClient.normalizeVietnamLocation("Da Nang")).isEqualTo("Da Nang, Vietnam");
        assertThat(JobFeedClient.normalizeVietnamLocation("Can Tho")).isEqualTo("Vietnam");
    }

    @Test
    void parsesSerpApiEdgeCasesFallbacksAndTruncation() {
        String longDesc = "<b>Hello</b> &nbsp;&amp;&lt;&gt; " + "word ".repeat(150);
        String body = """
                {
                  "jobs_results": [
                    {"title": "", "company_name": "VNG"},
                    {"title": "Java Dev", "company_name": ""},
                    {
                      "title": "Remote Engineer",
                      "company_name": "Acme",
                      "via": "   ",
                      "detected_extensions": {"work_from_home": true},
                      "apply_options": [{"link": "ftp://invalid.com/job"}],
                      "share_link": "https://share.google/job1",
                      "description": ""
                    },
                    {
                      "title": "Fulltime Remote",
                      "company_name": "Beta",
                      "via": "via VeryLongPublisherNameExceedingThirtyTwoCharacters",
                      "detected_extensions": {"work_from_home": true, "schedule_type": "Full-time"},
                      "apply_options": [{"link": "not a valid uri :::"}],
                      "share_link": "http://",
                      "description": "%s"
                    }
                  ]
                }
                """.formatted(longDesc);

        List<JobPosting> jobs = client.parseSerpApi(body);
        assertThat(jobs).hasSize(2);

        JobPosting first = jobs.get(0);
        assertThat(first.externalId()).isNotBlank();
        assertThat(first.source()).isEqualTo("Google Jobs VN");
        assertThat(first.workMode()).isEqualTo("Remote");
        assertThat(first.applyUrl()).isEqualTo("https://share.google/job1");
        assertThat(first.description()).isEmpty();

        JobPosting second = jobs.get(1);
        assertThat(second.source()).hasSize(32);
        assertThat(second.workMode()).isEqualTo("Remote · Full-time");
        assertThat(second.applyUrl()).startsWith("https://www.google.com/search?q=");
        assertThat(second.description()).hasSize(500).contains("Hello &<>");
    }

    @Test
    void parsesJSearchEdgeCasesSalaryDatesAndRemoteModes() {
        String body = """
                {
                  "data": [
                    {"job_id": "", "job_title": "A", "employer_name": "B", "job_apply_link": "https://a.com"},
                    {"job_id": "1", "job_title": "", "employer_name": "B", "job_apply_link": "https://a.com"},
                    {"job_id": "2", "job_title": "A", "employer_name": "", "job_apply_link": "https://a.com"},
                    {"job_id": "3", "job_title": "A", "employer_name": "B", "job_apply_link": "mailto:a@b.com", "job_google_link": ""},
                    {
                      "job_id": "js-1",
                      "job_title": "Backend",
                      "employer_name": "VNG",
                      "job_apply_link": "",
                      "job_google_link": "http://jobs.google.com/1",
                      "job_is_remote": true,
                      "job_min_salary": 1000,
                      "job_posted_at_datetime_utc": "2026-11-01T10:00:00Z"
                    },
                    {
                      "job_id": "js-2",
                      "job_title": "Frontend",
                      "employer_name": "FPT",
                      "job_apply_link": "https://fpt.vn/2",
                      "job_is_remote": true,
                      "job_employment_type": "PART_TIME",
                      "job_max_salary": 2000,
                      "job_salary_currency": "USD",
                      "job_posted_at_datetime_utc": "2026-11-01T10:00:00"
                    },
                    {
                      "job_id": "js-3",
                      "job_title": "QA",
                      "employer_name": "Tiki",
                      "job_apply_link": "https://tiki.vn/3",
                      "job_is_remote": false,
                      "job_posted_at_datetime_utc": "not-a-date"
                    }
                  ]
                }
                """;

        List<JobPosting> jobs = client.parseJSearch(body);
        assertThat(jobs).hasSize(3);

        assertThat(jobs.get(0).source()).isEqualTo("JSearch VN");
        assertThat(jobs.get(0).workMode()).isEqualTo("Remote");
        assertThat(jobs.get(0).salary()).isEqualTo("1000 USD");
        assertThat(jobs.get(0).publishedAt()).isEqualTo(Instant.parse("2026-11-01T10:00:00Z"));
        assertThat(jobs.get(0).applyUrl()).isEqualTo("http://jobs.google.com/1");

        assertThat(jobs.get(1).workMode()).isEqualTo("Remote · PART TIME");
        assertThat(jobs.get(1).salary()).isEqualTo("2000 USD");
        assertThat(jobs.get(1).publishedAt()).isEqualTo(Instant.parse("2026-11-01T10:00:00Z"));

        assertThat(jobs.get(2).workMode()).isEqualTo("Onsite / Hybrid");
        assertThat(jobs.get(2).salary()).isEmpty();
        assertThat(jobs.get(2).publishedAt()).isNull();
    }
}
