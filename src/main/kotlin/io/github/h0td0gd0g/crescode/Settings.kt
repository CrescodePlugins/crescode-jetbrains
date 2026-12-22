package io.github.h0td0gd0g.crescode

import com.intellij.DynamicBundle
import com.intellij.credentialStore.CredentialAttributes
import com.intellij.credentialStore.generateServiceName
import com.intellij.ide.passwordSafe.PasswordSafe
import com.intellij.openapi.components.BaseState
import com.intellij.openapi.components.RoamingType
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.SimplePersistentStateComponent
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.components.service
import com.intellij.openapi.options.BoundConfigurable
import com.intellij.openapi.project.ProjectManager
import com.intellij.ui.dsl.builder.COLUMNS_MEDIUM
import com.intellij.ui.dsl.builder.bindText
import com.intellij.ui.dsl.builder.columns
import com.intellij.ui.dsl.builder.panel
import org.jetbrains.annotations.PropertyKey

private const val BUNDLE = "messages.CrescodeBundle"

object CrescodeBundle : DynamicBundle(CrescodeBundle::class.java, BUNDLE)

fun message(@PropertyKey(resourceBundle = BUNDLE) key: String, vararg params: Any): String = CrescodeBundle.getMessage(key, *params)

const val DEFAULT_ADDRESS = "http://127.0.0.1:8080"

@Service
@State(name = "Crescode", storages = [Storage("crescode.xml", roamingType = RoamingType.DISABLED)])
class CrescodeSettings : SimplePersistentStateComponent<CrescodeSettings.Values>(Values()) {
    class Values : BaseState() {
        var address by string(DEFAULT_ADDRESS)
    }

    var address: String
        get() = state.address ?: DEFAULT_ADDRESS
        set(value) { state.address = value }

    companion object {
        fun get(): CrescodeSettings = service()
    }
}

/** One token for each address, so that it is never sent to another program on this computer. */
object Tokens {
    private fun key(origin: String) = CredentialAttributes(generateServiceName("Crescode", origin))
    fun get(origin: String): String? = PasswordSafe.instance.getPassword(key(origin))
    fun set(origin: String, token: String?) = PasswordSafe.instance.setPassword(key(origin), token)
}

class CrescodeConfigurable : BoundConfigurable(message("name")) {
    private val settings = CrescodeSettings.get()

    override fun createPanel() = panel {
        row(message("settings.address")) {
            textField().columns(COLUMNS_MEDIUM).bindText(settings::address)
                .comment(message("settings.addressHint"))
                .validationOnInput { if (runCatching { originOf(it.text) }.isFailure) error(message("settings.addressHint")) else null }
                .validationOnApply { if (runCatching { originOf(it.text) }.isFailure) error(message("settings.addressHint")) else null }
        }
    }

    override fun apply() {
        super.apply()
        ProjectManager.getInstance().openProjects.forEach { it.service<DesignService>().refreshLater() }
    }
}
