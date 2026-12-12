import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import net.sf.jasperreports.engine.DefaultJasperReportsContext;
import net.sf.jasperreports.engine.JRException;
import net.sf.jasperreports.engine.JasperCompileManager;

/**
 * Build tool, run by Maven (exec-maven-plugin, phase process-classes) as a single-file Java program:
 * compiles every {@code *.jrxml} in the source directory to a {@code *.jasper} in the output directory.
 *
 * <p>Report expressions are compiled with the JDK's own compiler ({@code javax.tools}), which the
 * build always has. The application therefore ships compiled templates only and needs neither the
 * Eclipse JDT compiler nor a JDK at run time (ADR-41). Any template error fails the build.
 *
 * <pre>java -cp &lt;compile classpath&gt; CompileReportTemplates.java &lt;source dir&gt; &lt;output dir&gt;</pre>
 */
public final class CompileReportTemplates {

    public static void main(String[] args) throws IOException, JRException {
        if (args.length != 2) {
            throw new IllegalArgumentException("usage: CompileReportTemplates <source dir> <output dir>");
        }
        Path source = Path.of(args[0]);
        Path output = Path.of(args[1]);
        DefaultJasperReportsContext.getInstance().setProperty("net.sf.jasperreports.compiler.java",
                "net.sf.jasperreports.engine.design.JRJavacCompiler");
        Files.createDirectories(output);

        List<Path> templates;
        try (Stream<Path> files = Files.list(source)) {
            templates = files.filter(f -> f.toString().endsWith(".jrxml")).sorted().toList();
        }
        if (templates.isEmpty()) {
            throw new IllegalStateException("No .jrxml templates in " + source.toAbsolutePath());
        }
        for (Path template : templates) {
            String name = template.getFileName().toString().replaceFirst("\\.jrxml$", ".jasper");
            JasperCompileManager.compileReportToFile(template.toString(), output.resolve(name).toString());
            System.out.println("[report-templates] compiled " + template.getFileName() + " -> " + name);
        }
    }

    private CompileReportTemplates() {
    }
}
