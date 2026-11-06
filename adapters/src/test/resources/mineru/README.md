# MinerU 測試資料說明

`content-list-synthetic.json` 是**合成資料**，不是真實 MinerU 輸出。

- 格式依 MinerU 官方 repo 的 content_list V1 渲染程式與單元測試整理（`mineru/render/_internal/content_list/v1.py`、`tests/unittest/test_content_list_render.py`，2026-11-06 查閱，對應 MinerU 4.0）。
- 欄位：`type`（text / table / image / equation / list / header / footer / page_number）、`text`、`text_level`、`table_body`（HTML）、`table_caption`、`image_caption`、`img_path`、`bbox`（0..1000 正規化）、`page_idx`（0 起算）。
- 本機無 NVIDIA GPU，尚未對真實 MinerU 服務錄製回應。有 GPU 主機後，應以真實輸出取代或補充此檔。
