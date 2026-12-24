fn main() {
    // Daftarkan command aplikasi ke ACL Tauri supaya hanya jendela yang
    // diberi permission di capabilities/default.json (jendela utama lokal)
    // yang boleh memanggilnya. Tanpa ini command aplikasi boleh dipanggil
    // jendela mana pun, termasuk jendela profil muse.ai.
    tauri_build::try_build(tauri_build::Attributes::new().app_manifest(
        tauri_build::AppManifest::new().commands(&[
            "get_supporter",
            "redeem_supporter_code",
            "list_profiles",
            "add_profile",
            "rename_profile",
            "set_profile_pinned",
            "reorder_profiles",
            "open_profile",
            "update_profile_route",
            "open_profile_popup_url",
            "delete_profile",
            "webview_nav",
            "get_tabs",
            "new_tab",
            "activate_tab",
            "close_tab",
            "set_skill_mode",
            "set_overlay_mode",
            "set_mail_mode",
            "open_external_url",
            "export_profiles",
            "export_profiles_encrypted",
            "decrypt_import_preview",
            "apply_encrypted_import",
            "set_profile_zoom",
            "get_memory_settings",
            "set_memory_settings",
            "set_language",
        ]),
    ))
    .expect("gagal menjalankan tauri-build");
}
