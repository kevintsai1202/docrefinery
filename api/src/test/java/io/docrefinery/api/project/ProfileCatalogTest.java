package io.docrefinery.api.project;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.docrefinery.core.profile.DomainProfile;
import io.docrefinery.core.profile.TopicDefinition;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 領域設定（Industry Profile YAML）的載入。
 */
class ProfileCatalogTest {

    @TempDir
    Path dir;

    @Test
    void loadsProfilesSortedById() throws IOException {
        Files.writeString(dir.resolve("gov-statistics.yaml"), """
                id: gov-statistics
                name: 政府統計報告
                description: 各部會與縣市政府的統計報告
                seedTopics:
                  - name: 就業與失業
                    description: 勞動參與、失業率、非典型就業
                  - name: 長期照顧
                """);
        Files.writeString(dir.resolve("finance.yml"), """
                id: finance
                name: 財務報告
                """);
        Files.writeString(dir.resolve("README.md"), "不是設定檔");

        ProfileCatalog catalog = ProfileCatalog.load(dir);

        assertThat(catalog.all()).extracting(DomainProfile::id).containsExactly("finance", "gov-statistics");
        DomainProfile gov = catalog.find("gov-statistics").orElseThrow();
        assertThat(gov.name()).isEqualTo("政府統計報告");
        assertThat(gov.seedTopics()).containsExactly(
                new TopicDefinition("就業與失業", "勞動參與、失業率、非典型就業"),
                new TopicDefinition("長期照顧", null));
        assertThat(catalog.find("finance").orElseThrow().seedTopics()).isEmpty();
        assertThat(catalog.find("nope")).isEmpty();
    }

    /** 設定檔有誤要在啟動時就失敗，並指出檔名。 */
    @Test
    void invalidProfileFailsWithFileName() throws IOException {
        Files.writeString(dir.resolve("broken.yaml"), "name: 缺少 id\n");

        assertThatThrownBy(() -> ProfileCatalog.load(dir))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("broken.yaml").hasMessageContaining("id");
    }

    @Test
    void duplicateIdFails() throws IOException {
        Files.writeString(dir.resolve("a.yaml"), "id: x\nname: A\n");
        Files.writeString(dir.resolve("b.yaml"), "id: x\nname: B\n");

        assertThatThrownBy(() -> ProfileCatalog.load(dir)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("重複");
    }

    /** 專案根目錄 profiles/ 的正式設定檔可載入（防止設定檔格式壞掉進版控）。 */
    @Test
    void repositoryProfilesAreValid() {
        Path repo = Files.isDirectory(Path.of("profiles")) ? Path.of("profiles") : Path.of("../profiles");

        assertThat(ProfileCatalog.load(repo).find("gov-statistics")).isPresent();
    }
}
