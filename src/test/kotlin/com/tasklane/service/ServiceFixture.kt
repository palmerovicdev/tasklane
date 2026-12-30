package com.tasklane.service

import com.intellij.ide.plugins.PluginUtil
import com.intellij.notification.Notification
import com.intellij.notification.NotificationGroup
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.Notifications
import com.intellij.openapi.application.Application
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Condition
import com.intellij.openapi.util.Disposer
import com.intellij.util.messages.MessageBus
import com.tasklane.data.config.TasklaneConfigService
import com.tasklane.data.config.TasklaneWorkspaceService
import com.tasklane.data.sqlite.TaskDb
import com.tasklane.diagnostics.TasklaneMetrics
import com.tasklane.domain.command.TaskCommand
import com.tasklane.domain.model.RepoKey
import com.tasklane.domain.model.StateId
import com.tasklane.domain.model.TaskId
import com.tasklane.domain.model.TasklaneConfig
import com.tasklane.repo.RepositoryRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.lang.reflect.Proxy
import java.nio.file.Files
import java.nio.file.Path
import java.util.Collections

/**
 * El [TaskService] de verdad, sobre una base en un temporal y **sin IDE**: la aplicación y el
 * proyecto son dos objetos que sólo saben dar los servicios que éste pide. Vale para lo que
 * pasa entre un comando y la base; nada de ventanas ni de tareas en segundo plano.
 */
internal class ServiceFixture private constructor(val root: Path) {

    /** Lo que se avisó, por su texto. */
    val notes: MutableList<String> = Collections.synchronizedList(ArrayList())

    private val services = HashMap<Class<*>, Any>()
    lateinit var service: TaskService
        private set

    val config: TasklaneConfigService get() = services.getValue(TasklaneConfigService::class.java) as TasklaneConfigService

    /** La misma base, abierta por otro. */
    fun other(): TaskDb = TaskDb.open(root.resolve(".idea/tasklane"))!!

    /** Hace [block] con la base reservada por otro programa. */
    fun <T> held(block: () -> T): T = other().use { db -> db.writer.transaction { block() } }

    fun create(id: String, state: StateId = TasklaneConfig.TODO) =
        service.apply(TaskCommand.Create(REPO, id, state, TasklaneConfig.NORMAL, id = TaskId(id)))

    companion object {
        val REPO = RepoKey("root")

        fun use(block: ServiceFixture.() -> Unit) {
            val root = Files.createTempDirectory("tasklane-service")
            val fixture = ServiceFixture(root)
            val parent = Disposer.newDisposable("ServiceFixture")
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            var project: Project? = null
            try {
                // Crear el grupo pregunta antes si ya existe: hasta que esté, no lo está.
                var group: NotificationGroup? = null
                val groups = stub(NotificationGroupManager::class.java) { name, _ -> if (name == "getNotificationGroup") group else null }
                val plugins = stub(PluginUtil::class.java) { _, _ -> null }
                val bus = stub(MessageBus::class.java) { name, _ -> if (name == "syncPublisher") fixture.listener else null }
                ApplicationManager.setApplication(
                    stub(Application::class.java) { name, args ->
                        when (name) {
                            "getService" -> when (args[0]) {
                                NotificationGroupManager::class.java -> groups
                                PluginUtil::class.java -> plugins
                                else -> null
                            }
                            "getMessageBus" -> bus
                            // Lo que iría al EDT, en el acto: los avisos. Lo que pida una ventana falla y da igual.
                            "invokeLater" -> runCatching { (args[0] as Runnable).run() }.let { null }
                            else -> null
                        }
                    },
                    parent,
                )
                group = NotificationGroup.balloonGroup(TaskService.NOTIFICATION_GROUP)
                project = stub(Project::class.java) { name, args ->
                    when (name) {
                        "getBasePath" -> root.toString()
                        "getService" -> fixture.services[args[0]]
                        "getMessageBus" -> bus
                        "getDisposed" -> Condition<Any?> { false }
                        else -> null
                    }
                }
                fixture.services[TasklaneConfigService::class.java] = TasklaneConfigService()
                fixture.services[TasklaneWorkspaceService::class.java] = TasklaneWorkspaceService()
                fixture.services[TasklaneMetrics::class.java] = TasklaneMetrics()
                fixture.services[RepositoryRegistry::class.java] = RepositoryRegistry(project, scope)
                fixture.service = TaskService(project, scope)
                fixture.block()
            } finally {
                scope.cancel()
                runCatching { fixture.service.dispose() }
                project?.let(Disposer::dispose)
                Disposer.dispose(parent)
                root.toFile().deleteRecursively()
            }
        }

        /** Una interfaz de la que sólo se contesta lo que [answer] sabe; lo demás, cero o `null`. */
        private fun <T : Any> stub(type: Class<T>, answer: (String, Array<out Any?>) -> Any?): T = type.cast(
            Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { self, method, args ->
                when (method.name) {
                    "hashCode" -> System.identityHashCode(self)
                    "equals" -> self === args?.get(0)
                    "toString" -> type.simpleName
                    else -> answer(method.name, args ?: emptyArray()) ?: when (method.returnType) {
                        java.lang.Boolean.TYPE -> false
                        Integer.TYPE -> 0
                        java.lang.Long.TYPE -> 0L
                        else -> null
                    }
                }
            },
        )
    }

    private val listener = object : Notifications {
        override fun notify(notification: Notification) {
            notes += notification.content
        }
    }
}
