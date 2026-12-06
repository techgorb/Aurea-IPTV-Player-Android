import java.io.File
import com.intellij.openapi.util.Disposer
import com.intellij.psi.PsiErrorElement
import com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.cli.jvm.compiler.EnvironmentConfigFiles
import org.jetbrains.kotlin.cli.jvm.compiler.KotlinCoreEnvironment
import org.jetbrains.kotlin.config.CompilerConfiguration
import org.jetbrains.kotlin.psi.KtPsiFactory

val disposable = Disposer.newDisposable()
val environment = KotlinCoreEnvironment.createForProduction(
    disposable,
    CompilerConfiguration(),
    EnvironmentConfigFiles.JVM_CONFIG_FILES
)
val factory = KtPsiFactory(environment.project)
val roots = listOf(File(System.getProperty("user.dir"), "app/src"), File(System.getProperty("user.dir"), "tests"))
val files = roots.flatMap { root ->
    if (root.isDirectory) root.walkTopDown().filter { it.extension == "kt" }.toList() else emptyList()
}.distinctBy { it.canonicalPath }
var failures = 0
for (file in files) {
    val parsed = factory.createFile(file.name, file.readText())
    val errors = PsiTreeUtil.findChildrenOfType(parsed, PsiErrorElement::class.java)
    if (errors.isNotEmpty()) {
        for (error in errors) {
            System.err.println("ERROR ${file.relativeTo(File(System.getProperty("user.dir"))).path}: ${error.errorDescription}: ${error.text.take(60)}")
        }
        failures += errors.size
    }
}
Disposer.dispose(disposable)
if (failures > 0) throw IllegalStateException("Kotlin syntax errors: $failures")
println("PASS Kotlin PSI: ${files.size} application and test Kotlin files syntactically parsed (not Android type compilation)")
