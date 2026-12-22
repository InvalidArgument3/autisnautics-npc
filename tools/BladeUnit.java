import org.junit.platform.engine.discovery.DiscoverySelectors;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;

public class BladeUnit {
    public static void main(String[] args) {
        var summary = new SummaryGeneratingListener();
        var request = LauncherDiscoveryRequestBuilder.request()
                .selectors(DiscoverySelectors.selectPackage("dev.autisnautics.npc")).build();
        LauncherFactory.create().execute(request, summary);
        var report = summary.getSummary();
        var out = new java.io.PrintWriter(System.out, true);
        report.printTo(out);
        report.printFailuresTo(out);
        System.exit(report.getTestsSucceededCount() == 0 || report.getTotalFailureCount() != 0 ? 1 : 0);
    }
}
