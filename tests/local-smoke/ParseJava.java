import java.io.*;
import java.nio.file.*;
import java.util.*;
import javax.tools.*;
import com.sun.source.util.JavacTask;
class ParseJava {
  public static void main(String[] args) throws Exception {
    var compiler = ToolProvider.getSystemJavaCompiler();
    var diagnostics = new DiagnosticCollector<JavaFileObject>();
    try (var manager = compiler.getStandardFileManager(diagnostics, null, null)) {
      var files = new ArrayList<File>();
      try (var stream = Files.walk(Path.of(args[0]))) {
        stream.filter(p -> p.toString().endsWith(".java")).forEach(p -> files.add(p.toFile()));
      }
      var task = (JavacTask) compiler.getTask(null, manager, diagnostics, List.of("-proc:none", "--release", "21"), null, manager.getJavaFileObjectsFromFiles(files));
      for (var unit : task.parse()) {}
      var errors = diagnostics.getDiagnostics().stream().filter(d -> d.getKind() == Diagnostic.Kind.ERROR).toList();
      errors.forEach(System.err::println);
      System.out.println("Java syntax: " + files.size() + " files parsed; " + errors.size() + " errors (not compilation)");
      if (!errors.isEmpty()) System.exit(1);
    }
  }
}
