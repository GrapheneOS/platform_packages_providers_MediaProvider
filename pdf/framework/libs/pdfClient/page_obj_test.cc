/*
 * Copyright (C) 2026 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

#include "utils/page_obj.h"

#include <android-base/file.h>
#include <gtest/gtest.h>

#include <string>
#include <unordered_set>
#include <vector>

#include "cpp/fpdf_scopers.h"
#include "fpdfview.h"
#include "utils/page_object_hider.h"

namespace {

static const std::string kTestdata = "testdata";
static const std::string kPageObject = "page_object.pdf";

std::string GetTestDataDir() {
    std::string testDir = android::base::GetExecutableDirectory();
    return android::base::GetExecutableDirectory();
}

std::string GetTestFile(std::string filename) {
    return GetTestDataDir() + "/" + kTestdata + "/" + filename;
}

ScopedFPDFDocument LoadTestDocument(const std::string filename) {
    return ScopedFPDFDocument(FPDF_LoadDocument(GetTestFile(filename).c_str(), nullptr));
}

TEST(PageObjectUtilsTest, GetPageObjectsOfTypeWithValidTypes) {
    ScopedFPDFDocument document = LoadTestDocument(kPageObject);
    FPDF_PAGE fpdfPage = FPDF_LoadPage(document.get(), 0);
    std::unordered_set<int> types = {FPDF_PAGEOBJ_PATH, FPDF_PAGEOBJ_IMAGE};
    std::vector<FPDF_PAGEOBJECT> objects_;
    pdfClient_utils::GetPageObjectsOfType(fpdfPage, types, &objects_);
    ASSERT_EQ(2, objects_.size());
    ASSERT_EQ(FPDF_PAGEOBJ_IMAGE, FPDFPageObj_GetType(objects_[0]));
    ASSERT_EQ(FPDF_PAGEOBJ_PATH, FPDFPageObj_GetType(objects_[1]));
}

TEST(PageObjectUtilsTest, GetPageObjectsOfTypeWithNoType) {
    ScopedFPDFDocument document = LoadTestDocument(kPageObject);
    FPDF_PAGE fpdfPage = FPDF_LoadPage(document.get(), 0);
    std::unordered_set<int> types = {};
    std::vector<FPDF_PAGEOBJECT> objects_;
    pdfClient_utils::GetPageObjectsOfType(fpdfPage, types, &objects_);
    ASSERT_EQ(0, objects_.size());
}

TEST(PageObjectUtilsTest, GetPageObjectsOfTypeWithAbsentType) {
    ScopedFPDFDocument document = LoadTestDocument(kPageObject);
    FPDF_PAGE fpdfPage = FPDF_LoadPage(document.get(), 0);
    std::unordered_set<int> types = {FPDF_PAGEOBJ_FORM};
    std::vector<FPDF_PAGEOBJECT> objects_;
    pdfClient_utils::GetPageObjectsOfType(fpdfPage, types, &objects_);
    ASSERT_EQ(0, objects_.size());
}

TEST(PageObjectUtilsTest, TestPageObjUtilSetPageObjectsVisibilityToFalse) {
    ScopedFPDFDocument document = LoadTestDocument(kPageObject);
    FPDF_PAGE fpdfPage = FPDF_LoadPage(document.get(), 0);
    std::unordered_set<int> types = {FPDF_PAGEOBJ_PATH, FPDF_PAGEOBJ_IMAGE};
    std::vector<FPDF_PAGEOBJECT> objects_;
    pdfClient_utils::GetPageObjectsOfType(fpdfPage, types, &objects_);
    pdfClient_utils::SetPageObjectsVisibility(objects_, false);
    for (const auto& object : objects_) {
        int visible;
        FPDFPageObj_GetIsActive(object, &visible);
        ASSERT_FALSE(visible);
    }
}

TEST(PageObjectUtilsTest, TestPageObjUtilSetPageObjectsVisibilityToTrue) {
    ScopedFPDFDocument document = LoadTestDocument(kPageObject);
    FPDF_PAGE fpdfPage = FPDF_LoadPage(document.get(), 0);
    std::unordered_set<int> types = {FPDF_PAGEOBJ_PATH, FPDF_PAGEOBJ_IMAGE};
    std::vector<FPDF_PAGEOBJECT> objects_;
    pdfClient_utils::GetPageObjectsOfType(fpdfPage, types, &objects_);
    // First set to false, since it is true by default.
    pdfClient_utils::SetPageObjectsVisibility(objects_, false);
    // Set to true and check if the function behaves correctly.
    pdfClient_utils::SetPageObjectsVisibility(objects_, true);
    for (const auto& object : objects_) {
        int visible;
        FPDFPageObj_GetIsActive(object, &visible);
        ASSERT_TRUE(visible);
    }
}

}  // namespace