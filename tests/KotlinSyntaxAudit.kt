import com.intellij.openapi.util.Disposer
import com.intellij.psi.PsiErrorElement
import com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.cli.common.CLIConfigurationKeys
import org.jetbrains.kotlin.cli.common.messages.MessageCollector
import org.jetbrains.kotlin.cli.jvm.compiler.EnvironmentConfigFiles
import org.jetbrains.kotlin.cli.jvm.compiler.KotlinCoreEnvironment
import org.jetbrains.kotlin.config.CompilerConfiguration
import org.jetbrains.kotlin.psi.KtPsiFactory
import java.io.File

fun main(args:Array<String>) {
    val root=File(args.firstOrNull() ?: error("Kotlin source path required"))
    val disposable=Disposer.newDisposable()
    try {
        val configuration=CompilerConfiguration()
        configuration.put(CLIConfigurationKeys.MESSAGE_COLLECTOR_KEY,MessageCollector.NONE)
        val env=KotlinCoreEnvironment.createForProduction(disposable,configuration,EnvironmentConfigFiles.JVM_CONFIG_FILES)
        val factory=KtPsiFactory(env.project)
        val files=root.walkTopDown().filter {it.isFile && it.extension=="kt"}.toList()
        val failures=ArrayList<String>()
        for (file in files) {
            val ktFile=factory.createFile(file.name,file.readText())
            val errs=PsiTreeUtil.collectElementsOfType(ktFile,PsiErrorElement::class.java)
            errs.take(10).forEach {failures.add("${file.name}: ${it.errorDescription}")}
        }
        println("Kotlin PSI syntax: ${files.size} files checked; ${failures.size} issues")
        failures.take(30).forEach(::println)
        if (failures.isNotEmpty()) error("Kotlin syntax errors")
    } finally {Disposer.dispose(disposable)}
}
