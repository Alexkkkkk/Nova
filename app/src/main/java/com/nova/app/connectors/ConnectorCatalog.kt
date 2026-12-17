package com.nova.app.connectors

/**
 * Описание коннектора в панели «Connectors».
 *
 * [wired] = true только для тех коннекторов, которые реально связаны с кодом Nova.
 * Сейчас это GitHub: коммиты файлов и issue-отчёты через REST API с токеном из
 * EncryptedSharedPreferences. Остальные коннекторы показаны в списке как в макете,
 * но в офлайн-сборке не подключены: Nova не отправляет содержимое чатов наружу.
 */
data class ConnectorSpec(
    val id: String,
    val title: String,
    val description: String,
    val beta: Boolean = false,
    val wired: Boolean = false,
    val externalUrl: String? = null
)

object ConnectorCatalog {

    const val GITHUB = "github"
    const val COLAB = "colab"

    val connectors: List<ConnectorSpec> = listOf(
        ConnectorSpec(
            id = GITHUB,
            title = "GitHub",
            description = "Коммиты файлов и issue-отчёты через GitHub REST API: fine-grained токен хранится " +
                "в EncryptedSharedPreferences и не передаётся модели.",
            wired = true
        ),
        ConnectorSpec(
            id = "browser",
            title = "My Browser",
            description = "Доступ к открытым вкладкам браузера устройства требует отдельного расширения и сети."
        ),
        ConnectorSpec(
            id = "gmail",
            title = "Gmail",
            description = "Почтовый коннектор требует OAuth-приложения Google и постоянного выхода в интернет."
        ),
        ConnectorSpec(
            id = "google_calendar",
            title = "Google Calendar",
            description = "Календарный коннектор требует OAuth-доступа к аккаунту Google."
        ),
        ConnectorSpec(
            id = "instagram",
            title = "Instagram",
            description = "Публикация и чтение требуют токена Instagram Graph API.",
            beta = true
        ),
        ConnectorSpec(
            id = "outlook_mail",
            title = "Outlook Mail",
            description = "Почтовый коннектор требует регистрации приложения в Microsoft Entra ID."
        ),
        ConnectorSpec(
            id = "google_workspace",
            title = "Google Workspace",
            description = "Доступ к Docs, Drive и Sheets требует OAuth-приложения Google Workspace."
        ),
        ConnectorSpec(
            id = COLAB,
            title = "Google Colab",
            description = "Открывает официальный Google Colab в браузере. Вход выполняется Google, " +
                "а пароль и токен не хранятся в Nova.",
            externalUrl = "https://colab.research.google.com/github/Alexkkkkk/Nova/blob/main/training/Nova_Qwen2_5_LoRA_Colab.ipynb"
        ),
        ConnectorSpec(
            id = "meta_ads",
            title = "Meta Ads Manager",
            description = "Чтение кампаний требует токена Marketing API и рекламного аккаунта.",
            beta = true
        ),
        ConnectorSpec(
            id = "outlook_calendar",
            title = "Outlook Calendar",
            description = "Календарный коннектор требует регистрации приложения в Microsoft Entra ID."
        )
    )
}
