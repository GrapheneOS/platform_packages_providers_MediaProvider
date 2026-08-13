/*
 * Copyright (C) 2024 The Android Open Source Project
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

#include "page.h"

#include <android-base/file.h>
#include <android/api-level.h>
#include <gtest/gtest.h>

#include <memory>
#include <string>

// Goes first due to conflicts.
#include "document.h"
#include "image_object.h"
#include "page_object.h"
#include "path_object.h"
#include "rect.h"
#include "text_object.h"
// #include "file/base/path.h"
#include "cpp/fpdf_scopers.h"
#include "fpdfview.h"

namespace {

using ::pdfClient::Annotation;
using ::pdfClient::Color;
using ::pdfClient::CourierNew;
using ::pdfClient::Document;
using ::pdfClient::Font;
using ::pdfClient::font_names;
using ::pdfClient::FreeTextAnnotation;
using ::pdfClient::GotoLink;
using ::pdfClient::Helvetica;
using ::pdfClient::ImageObject;
using ::pdfClient::Matrix;
using ::pdfClient::Page;
using ::pdfClient::PageObject;
using ::pdfClient::PathObject;
using ::pdfClient::Point_f;
using ::pdfClient::Rectangle_i;
using ::pdfClient::StampAnnotation;
using ::pdfClient::Symbol;
using ::pdfClient::TextObject;
using ::pdfClient::TimesNewRoman;
using ::pdfClient_utils::Rotation;

static const std::string kTestdata = "testdata";
static const std::string kSekretNoPassword = "sekret_no_password.pdf";
static const std::string kPageObject = "page_object.pdf";
static const std::string kAnnotation = "annotation.pdf";
static const std::string kOverlappingPageObject = "overlapping_page_object.pdf";
static const std::string kIncreasingDimPDF = "reorder_pdf.pdf";
static const std::string kGotoLinkFile = "goto_link.pdf";

std::string GetTestDataDir() {
    return android::base::GetExecutableDirectory();
}

std::string GetTestFile(std::string filename) {
    return GetTestDataDir() + "/" + kTestdata + "/" + filename;
}

ScopedFPDFDocument LoadTestDocument(const std::string filename) {
    return ScopedFPDFDocument(FPDF_LoadDocument(GetTestFile(filename).c_str(), nullptr));
}

// Note on coordinates used in below tests:
// This document has height == 792. Due to constraints of rect.h functions
// that require top < bottom, top/bottom are flipped from what page
// coordinates normally would be in these examples. So expected values when
// we consume the rectangles in this test are: top = (792 - bottom),
// bottom = (792 - top).

/*
 * Test that when a single rectangle is passed to NotifyInvalidRect
 * invalid_rect_ will match its coordinates.
 */
TEST(Test, NotifyInvalidRectSingleRectTest) {
    Document doc(LoadTestDocument(kSekretNoPassword), false);

    std::shared_ptr<Page> page = doc.GetPage(0);
    EXPECT_FALSE(page->HasInvalidRect());
    page->NotifyInvalidRect(pdfClient::IntRect(100, 100, 200, 200));

    EXPECT_TRUE(page->HasInvalidRect());
    Rectangle_i expected = Rectangle_i{100, 592, 200, 692};
    ASSERT_EQ(expected, page->ConsumeInvalidRect());
}

/*
 * Tests the coalescing of rectangles. Result should be the minimal rectangle
 * that covers all rectangles that have been added.
 */
TEST(Test, NotifyInvalidRectCoalesceTest) {
    Document doc(LoadTestDocument(kSekretNoPassword), false);

    std::shared_ptr<Page> page = doc.GetPage(0);
    EXPECT_FALSE(page->HasInvalidRect());

    page->NotifyInvalidRect(pdfClient::IntRect(100, 100, 200, 200));
    page->NotifyInvalidRect(pdfClient::IntRect(400, 100, 500, 200));
    page->NotifyInvalidRect(pdfClient::IntRect(100, 400, 200, 500));
    EXPECT_TRUE(page->HasInvalidRect());
    Rectangle_i expected = Rectangle_i{100, 292, 500, 692};
    ASSERT_EQ(expected, page->ConsumeInvalidRect());
}

/*
 * Tests adding a rectangle to invalid_rect_ whose area is already covered by
 * the existing rect. Should not change boundaries.
 */
TEST(Test, NotifyInvalidRectAlreadyCoveredTest) {
    Document doc(LoadTestDocument(kSekretNoPassword), false);

    std::shared_ptr<Page> page = doc.GetPage(0);
    EXPECT_FALSE(page->HasInvalidRect());

    page->NotifyInvalidRect(pdfClient::IntRect(100, 100, 200, 200));
    page->NotifyInvalidRect(pdfClient::IntRect(400, 100, 500, 200));
    page->NotifyInvalidRect(pdfClient::IntRect(100, 400, 200, 500));
    // add a rectangle that's already covered by existing one
    page->NotifyInvalidRect(pdfClient::IntRect(400, 400, 500, 500));
    EXPECT_TRUE(page->HasInvalidRect());
    Rectangle_i expected = Rectangle_i{100, 292, 500, 692};
    ASSERT_EQ(expected, page->ConsumeInvalidRect());
}

/**
 * Try calling NotifyInvalidRect with negative indices. No error should be
 * thrown. Confirm all rectangles have been ignored by the page.
 */
TEST(Test, NotifyInvalidRectNegativeIndicesTest) {
    Document doc(LoadTestDocument(kSekretNoPassword), false);
    std::shared_ptr<Page> page = doc.GetPage(0);

    page->NotifyInvalidRect(pdfClient::IntRect(-100, 100, 200, 200));
    page->NotifyInvalidRect(pdfClient::IntRect(400, -100, 500, 200));
    page->NotifyInvalidRect(pdfClient::IntRect(100, 400, -200, 500));
    page->NotifyInvalidRect(pdfClient::IntRect(400, 400, 500, -500));
    EXPECT_FALSE(page->HasInvalidRect());
}

/**
 * Try calling NotifyInvalidRect with empty rectangles. No error should be
 * thrown. Confirm all rectangles have been ignored by the page.
 */
TEST(Test, NotifyInvalidRectEmptyRectanglesTest) {
    Document doc(LoadTestDocument(kSekretNoPassword), false);
    std::shared_ptr<Page> page = doc.GetPage(0);

    page->NotifyInvalidRect(pdfClient::IntRect(100, 200, 100, 500));
    page->NotifyInvalidRect(pdfClient::IntRect(100, 400, 500, 400));
    page->NotifyInvalidRect(pdfClient::Rectangle_i{100, 200, 0, 500});
    page->NotifyInvalidRect(pdfClient::Rectangle_i{100, 400, 500, 0});
    EXPECT_FALSE(page->HasInvalidRect());
}

/**
 * Test that calling ConsumeInvalidRect resets the rectangle in the Page.
 */
TEST(Test, ConsumeInvalidRectResetsRectTest) {
    Document doc(LoadTestDocument(kSekretNoPassword), false);
    std::shared_ptr<Page> page = doc.GetPage(0);

    // doesn't have one
    EXPECT_FALSE(page->HasInvalidRect());
    page->NotifyInvalidRect(pdfClient::IntRect(100, 100, 200, 200));

    // now has one
    page->NotifyInvalidRect(pdfClient::IntRect(100, 100, 200, 200));
    EXPECT_TRUE(page->HasInvalidRect());

    // no longer has one
    page->ConsumeInvalidRect();
    EXPECT_FALSE(page->HasInvalidRect());

    // if we call Consume anyway we will receive empty rect
    Rectangle_i expected = Rectangle_i{0, 0, 0, 0};
    ASSERT_EQ(expected, page->ConsumeInvalidRect());
}

TEST(Test, InvalidPageNumberTest) {
    if (android_get_device_api_level() < __ANDROID_API_S__) {
        // Pdf client is not exposed on R and for some unknown reason this test fails
        // on non-64 architectures. See - b/381994039
        // We could disable all the tests here for R.
        GTEST_SKIP();
    }
    Document doc(LoadTestDocument(kSekretNoPassword), false);
    // The document has only one page but we fetch the second one.
    std::shared_ptr<Page> page = doc.GetPage(1);

    // The above call succeeds and returns a non-null ptr.
    ASSERT_NE(nullptr, page);
    // Even though the underlying pointer is null.
    ASSERT_EQ(nullptr, page->Get());

    // Rest of the calls should give some default values.
    EXPECT_EQ(-1, page->NumChars());
    std::string str_with_null = "\0";
    EXPECT_EQ(1, page->GetTextUtf8().size());  // Returns "\0"
    EXPECT_EQ('\0', page->GetUnicode(0));
    EXPECT_EQ(0, page->Width());
    EXPECT_EQ(0, page->Height());

    Rectangle_i expected = Rectangle_i{0, 0, 0, 0};
    EXPECT_EQ(expected, page->Dimensions());
    EXPECT_EQ(false, page->HasInvalidRect());
    EXPECT_EQ(0, page->GetGotoLinks().size());
    // The following should not crash, we do not expect anything in return.
    page->InitializeFormFilling();
    page->TerminateFormFilling();
}

TEST(Test, GetPageObjectsTest) {
    Document doc(LoadTestDocument(kPageObject), false);

    std::shared_ptr<Page> page = doc.GetPage(0);
    std::vector<PageObject*> pageObjects = page->GetPageObjects();

    // Check for PageObjects size.
    ASSERT_EQ(3, pageObjects.size());
    // Check for the first PageObject to be ImageObject.
    ASSERT_EQ(PageObject::Type::Image, pageObjects[0]->GetType());
    // Check for the second PageObject to be PathObject.
    ASSERT_EQ(PageObject::Type::Path, pageObjects[1]->GetType());
    // Check for the third PageObject to be TextObject.
    ASSERT_EQ(PageObject::Type::Text, pageObjects[2]->GetType());
}

TEST(Test, GetTopPageObjectAtPosition_AtOrigin) {
    Document doc(LoadTestDocument(kOverlappingPageObject), false);
    std::shared_ptr<Page> page = doc.GetPage(0);

    auto testPoint = Point_f(0, 0);
    auto mappedTestPoint = page->DeviceToPage(testPoint);
    std::unordered_set<int> types;
    types.insert(3);  // image type

    auto result = page->GetTopPageObjectAtPosition(mappedTestPoint, types);

    // Assert no page object found at origin
    assert(null == result.second);
}

TEST(Test, GetTopPageObjectAtPosition_AtImagePoint) {
    Document doc(LoadTestDocument(kOverlappingPageObject), false);
    std::shared_ptr<Page> page = doc.GetPage(0);

    auto testPoint = Point_f(310, 400);  // position of image object
    auto mappedTestPoint = page->DeviceToPage(testPoint);
    std::unordered_set<int> types;
    types.insert(1);  // text type
    types.insert(3);  // image type

    auto result = page->GetTopPageObjectAtPosition(mappedTestPoint, types);

    // Check for the first PageObject to be ImageObject.
    ASSERT_EQ(PageObject::Type::Image, result.second->GetType());
}

TEST(Test, GetTopPageObjectAtPosition_WithTextType) {
    Document doc(LoadTestDocument(kOverlappingPageObject), false);
    std::shared_ptr<Page> page = doc.GetPage(0);
    // provide test point where image is top object
    auto testPoint = Point_f(310, 400);
    auto mappedTestPoint = page->DeviceToPage(testPoint);
    std::unordered_set<int> types;
    types.insert(1);  // text type

    auto result = page->GetTopPageObjectAtPosition(mappedTestPoint, types);
    // since image is present at test point and we queried only for text type, assert null returned.
    assert(null == result.second);
}

TEST(Test, GetTopPageObjectAtPosition_WithAllType) {
    Document doc(LoadTestDocument(kOverlappingPageObject), false);
    std::shared_ptr<Page> page = doc.GetPage(0);

    auto testPoint = Point_f(80, 100);  // Position of path object
    auto mappedTestPoint = page->DeviceToPage(testPoint);
    std::unordered_set<int> types;

    auto result = page->GetTopPageObjectAtPosition(mappedTestPoint, types);

    ASSERT_EQ(PageObject::Type::Path, result.second->GetType());
}

TEST(Test, AddImagePageObjectTest) {
    Document doc(LoadTestDocument(kPageObject), false);
    std::shared_ptr<Page> page = doc.GetPage(0);

    std::vector<PageObject*> initialPageObjects = page->GetPageObjects();

    // Create Image Object.
    auto imageObject = std::make_unique<ImageObject>();

    // Create FPDF Bitmap.
    imageObject->bitmap_ = ScopedFPDFBitmap(FPDFBitmap_Create(100, 100, 1));
    FPDFBitmap_FillRect(imageObject->bitmap_.get(), 0, 0, 100, 100, 0xFF000000);

    // Set Matrix.
    imageObject->device_matrix_ = {1.0f, 0, 0, 1.0f, 0, 0};

    // Add the page object.
    ASSERT_EQ(page->AddPageObject(std::move(imageObject)), initialPageObjects.size());

    // Get Cache Updated PageObjects
    std::vector<PageObject*> cacheUpdatedPageObjects = page->GetPageObjects();

    // Assert that the size has increased by one.
    ASSERT_EQ(initialPageObjects.size() + 1, cacheUpdatedPageObjects.size());
    // Check for the first PageObject to be ImageObject.
    ASSERT_EQ(PageObject::Type::Image, cacheUpdatedPageObjects[0]->GetType());
    // Check for the second PageObject to be PathObject.
    ASSERT_EQ(PageObject::Type::Path, cacheUpdatedPageObjects[1]->GetType());
    // Check for the third PageObject to be TextObject.
    ASSERT_EQ(PageObject::Type::Text, cacheUpdatedPageObjects[2]->GetType());
    // Check for the fourth PageObject to be ImageObject.
    ASSERT_EQ(PageObject::Type::Image, cacheUpdatedPageObjects[3]->GetType());

    // Get Updated PageObjects
    std::vector<PageObject*> updatedPageObjects = page->GetPageObjects(true);

    // Assert that the size has increased by one.
    ASSERT_EQ(initialPageObjects.size() + 1, updatedPageObjects.size());
    // Check for the first PageObject to be ImageObject.
    ASSERT_EQ(PageObject::Type::Image, updatedPageObjects[0]->GetType());
    // Check for the second PageObject to be PathObject.
    ASSERT_EQ(PageObject::Type::Path, updatedPageObjects[1]->GetType());
    // Check for the third PageObject to be TextObject.
    ASSERT_EQ(PageObject::Type::Text, updatedPageObjects[2]->GetType());
    // Check for the fourth PageObject to be ImageObject.
    ASSERT_EQ(PageObject::Type::Image, updatedPageObjects[3]->GetType());
}

TEST(Test, AddPathPageObject) {
    Document doc(LoadTestDocument(kPageObject), false);
    std::shared_ptr<Page> page = doc.GetPage(0);

    std::vector<PageObject*> initialPageObjects = page->GetPageObjects();

    // Create Path Object.
    auto pathObject = std::make_unique<PathObject>();

    // Command Simple Path
    pathObject->segments_.emplace_back(PathObject::Segment::Command::Move, 0.0f, 0.0f);
    pathObject->segments_.emplace_back(PathObject::Segment::Command::Line, 100.0f, 150.0f);
    pathObject->segments_.emplace_back(PathObject::Segment::Command::Line, 150.0f, 150.0f);

    // Set Render Mode
    pathObject->render_mode_ = PathObject::RenderMode::Stroke;

    // Set PathObject Matrix.
    pathObject->device_matrix_ = {1.0f, 0, 0, 1.0f, 0, 0};

    // Add the page object.
    ASSERT_EQ(page->AddPageObject(std::move(pathObject)), initialPageObjects.size());

    // Get Cache Updated PageObjects
    std::vector<PageObject*> cacheUpdatedPageObjects = page->GetPageObjects();

    // Assert that the size has increased by one.
    ASSERT_EQ(initialPageObjects.size() + 1, cacheUpdatedPageObjects.size());
    // Check for the first PageObject to be ImageObject.
    ASSERT_EQ(PageObject::Type::Image, cacheUpdatedPageObjects[0]->GetType());
    // Check for the second PageObject to be PathObject.
    ASSERT_EQ(PageObject::Type::Path, cacheUpdatedPageObjects[1]->GetType());
    // Check for the third PageObject to be TextObject.
    ASSERT_EQ(PageObject::Type::Text, cacheUpdatedPageObjects[2]->GetType());
    // Check for the fourth PageObject to be PathObject.
    ASSERT_EQ(PageObject::Type::Path, cacheUpdatedPageObjects[3]->GetType());

    // Verify data attributes of newly added PathObject.
    PathObject* newPathObject = static_cast<PathObject*>(cacheUpdatedPageObjects[3]);

    // Check for added render mode.
    ASSERT_EQ(newPathObject->render_mode_, PathObject::RenderMode::Stroke);
    // Check for added matrix.
    ASSERT_EQ(newPathObject->device_matrix_, Matrix(1.0f, 0, 0, 1.0f, 0, 0));

    // Get Updated PageObjects
    std::vector<PageObject*> updatedPageObjects = page->GetPageObjects(true);

    // Assert that the size has increased by one.
    ASSERT_EQ(initialPageObjects.size() + 1, updatedPageObjects.size());
    // Check for the first PageObject to be ImageObject.
    ASSERT_EQ(PageObject::Type::Image, updatedPageObjects[0]->GetType());
    // Check for the second PageObject to be PathObject.
    ASSERT_EQ(PageObject::Type::Path, updatedPageObjects[1]->GetType());
    // Check for the third PageObject to be TextObject.
    ASSERT_EQ(PageObject::Type::Text, updatedPageObjects[2]->GetType());
    // Check for the fourth PageObject to be PathObject.
    ASSERT_EQ(PageObject::Type::Path, updatedPageObjects[3]->GetType());

    // Verify data attributes of newly added PathObject.
    newPathObject = static_cast<PathObject*>(updatedPageObjects[3]);

    // Check for added render mode.
    ASSERT_EQ(newPathObject->render_mode_, PathObject::RenderMode::Stroke);
    // Check for added matrix.
    ASSERT_EQ(newPathObject->device_matrix_, Matrix(1.0f, 0, 0, 1.0f, 0, 0));
}

TEST(Test, AddTextPageObject) {
    Document doc(LoadTestDocument(kPageObject), false);
    std::shared_ptr<Page> page = doc.GetPage(0);

    std::vector<PageObject*> initialPageObjects = page->GetPageObjects();

    int page_objects_size = initialPageObjects.size();

    // Assert font_names vector contains font name as per right order.
    ASSERT_EQ(font_names[0], CourierNew);
    ASSERT_EQ(font_names[1], Helvetica);
    ASSERT_EQ(font_names[2], Symbol);
    ASSERT_EQ(font_names[3], TimesNewRoman);

    for (int index = 0; index < font_names.size(); index++) {
        // Create Text Object.
        auto textObject = std::make_unique<TextObject>();

        // Set Font.
        textObject->font_ = Font(font_names[index], static_cast<Font::Family>(index), true, true);

        // Set Font Size.
        textObject->font_size_ = 10.0f;

        // Set Text.
        textObject->text_ = L"Hello World!";

        // Set Text Render Mode.
        textObject->render_mode_ = TextObject::RenderMode::Stroke;

        // Set TextObject Color.
        textObject->fill_color_ = Color(0, 0, 255, 255);

        // Set TextObject Matrix.
        textObject->device_matrix_ = {1.0f, 0, 0, 1.0f, 0, 0};

        // Add the page object.
        if (index != 2) {
            ASSERT_EQ(page->AddPageObject(std::move(textObject)), page_objects_size++);
        } else {
            // Symbol-BoldItalic is not a font.
            ASSERT_EQ(page->AddPageObject(std::move(textObject)), -1);
        }
    }

    // Get Cache Updated PageObjects
    std::vector<PageObject*> cacheUpdatedPageObjects = page->GetPageObjects();

    // Assert that the size has increased by three.
    ASSERT_EQ(initialPageObjects.size() + 3, cacheUpdatedPageObjects.size());
    // Check for the first PageObject to be ImageObject.
    ASSERT_EQ(PageObject::Type::Image, cacheUpdatedPageObjects[0]->GetType());
    // Check for the second PageObject to be PathObject.
    ASSERT_EQ(PageObject::Type::Path, cacheUpdatedPageObjects[1]->GetType());
    // Check for the third PageObject to be TextObject.
    ASSERT_EQ(PageObject::Type::Text, cacheUpdatedPageObjects[2]->GetType());
    // Check for the added PageObjects to be TextObjects.
    for (int index = 3; index < page_objects_size; index++) {
        ASSERT_EQ(PageObject::Type::Text, cacheUpdatedPageObjects[index]->GetType());
    }

    // Get Updated PageObjects
    std::vector<PageObject*> updatedPageObjects = page->GetPageObjects(true);

    // Assert that the size has increased by three.
    ASSERT_EQ(initialPageObjects.size() + 3, updatedPageObjects.size());
    // Check for the first PageObject to be ImageObject.
    ASSERT_EQ(PageObject::Type::Image, updatedPageObjects[0]->GetType());
    // Check for the second PageObject to be PathObject.
    ASSERT_EQ(PageObject::Type::Path, updatedPageObjects[1]->GetType());
    // Check for the third PageObject to be TextObject.
    ASSERT_EQ(PageObject::Type::Text, updatedPageObjects[2]->GetType());
    // Check for the added PageObjects to be TextObjects.
    for (int index = 3; index < page_objects_size; index++) {
        ASSERT_EQ(PageObject::Type::Text, updatedPageObjects[index]->GetType());
    }
}

TEST(Test, RemovePageObjectTest) {
    Document doc(LoadTestDocument(kPageObject), false);

    std::shared_ptr<Page> page = doc.GetPage(0);

    std::vector<PageObject*> initialPageObjects = page->GetPageObjects();

    // Remove a pageObject
    EXPECT_TRUE(page->RemovePageObject(0));

    // Get Cache Updated PageObjects after removal.
    std::vector<PageObject*> cacheUpdatedPageObjects = page->GetPageObjects();

    ASSERT_EQ(initialPageObjects.size() - 1, cacheUpdatedPageObjects.size());

    // Get Updated PageObjects after removal.
    std::vector<PageObject*> updatedPageObjects = page->GetPageObjects(true);

    ASSERT_EQ(initialPageObjects.size() - 1, updatedPageObjects.size());
}

TEST(Test, UpdateImagePageObjectTest) {
    Document doc(LoadTestDocument(kPageObject), false);
    std::shared_ptr<Page> page = doc.GetPage(0);

    // Get initial page objects.
    std::vector<PageObject*> initialPageObjects = page->GetPageObjects();

    // Create Image Object.
    auto imageObject = std::make_unique<ImageObject>();

    // Create FPDF Bitmap.
    imageObject->bitmap_ = ScopedFPDFBitmap(FPDFBitmap_Create(100, 110, 1));
    FPDFBitmap_FillRect(imageObject->bitmap_.get(), 0, 0, 100, 110, 0xFF0000FF);

    // Set Matrix.
    Matrix update_matrix = {2.0f, 3.0f, 4.0f, 2.0f, 1.0f, -2.0f};
    imageObject->device_matrix_ = update_matrix;

    // Update the page object.
    EXPECT_TRUE(page->UpdatePageObject(0, std::move(imageObject)));

    // Get the cache updated page objects.
    std::vector<PageObject*> cacheUpdatedPageObjects = page->GetPageObjects();

    // Check for size equality.
    ASSERT_EQ(initialPageObjects.size(), cacheUpdatedPageObjects.size());

    // Check for updated bitmap.
    ASSERT_EQ(FPDFBitmap_GetWidth(
                      static_cast<ImageObject*>(cacheUpdatedPageObjects[0])->bitmap_.get()),
              100);
    ASSERT_EQ(FPDFBitmap_GetHeight(
                      static_cast<ImageObject*>(cacheUpdatedPageObjects[0])->bitmap_.get()),
              110);

    // Check for updated matrix.
    ASSERT_EQ(cacheUpdatedPageObjects[0]->device_matrix_, update_matrix);

    // Get the updated page objects.
    std::vector<PageObject*> updatedPageObjects = page->GetPageObjects(true);

    // Check for size equality.
    ASSERT_EQ(initialPageObjects.size(), updatedPageObjects.size());

    // Check for updated bitmap.
    ASSERT_EQ(FPDFBitmap_GetWidth(static_cast<ImageObject*>(updatedPageObjects[0])->bitmap_.get()),
              100);
    ASSERT_EQ(FPDFBitmap_GetHeight(static_cast<ImageObject*>(updatedPageObjects[0])->bitmap_.get()),
              110);

    // Check for updated matrix.
    ASSERT_EQ(updatedPageObjects[0]->device_matrix_, update_matrix);
}

TEST(Test, UpdatePathPageObjectTest) {
    Document doc(LoadTestDocument(kPageObject), false);
    std::shared_ptr<Page> page = doc.GetPage(0);

    // Get initial page objects.
    std::vector<PageObject*> initialPageObjects = page->GetPageObjects();

    // Create Path Object.
    auto pathObject = std::make_unique<PathObject>();

    // Update fill Color.
    Color update_fill_color = Color(255, 0, 0, 255);
    pathObject->fill_color_ = update_fill_color;

    // Update Draw Mode.
    pathObject->render_mode_ = PathObject::RenderMode::Fill;

    // Set Matrix.
    Matrix update_matrix = {2.0f, -3.0f, 2.0f, 2.0f, -1.0f, 2.0f};
    pathObject->device_matrix_ = update_matrix;

    // Update the page object.
    EXPECT_TRUE(page->UpdatePageObject(1, std::move(pathObject)));

    // Get cache updated page objects
    std::vector<PageObject*> cacheUpdatedPageObjects = page->GetPageObjects();

    // Check for updated fill Color.
    ASSERT_EQ(cacheUpdatedPageObjects[1]->fill_color_, update_fill_color);

    // Check for updated Draw Mode.
    ASSERT_EQ(static_cast<PathObject*>(cacheUpdatedPageObjects[1])->render_mode_,
              PathObject::RenderMode::Fill);

    // Check for updated matrix.
    ASSERT_EQ(cacheUpdatedPageObjects[1]->device_matrix_, update_matrix);

    // Get the updated page objects.
    std::vector<PageObject*> updatedPageObjects = page->GetPageObjects(true);

    // Check for updated fill Color.
    ASSERT_EQ(updatedPageObjects[1]->fill_color_, update_fill_color);

    // Check for updated Draw Mode.
    ASSERT_EQ(static_cast<PathObject*>(updatedPageObjects[1])->render_mode_,
              PathObject::RenderMode::Fill);

    // Check for updated matrix.
    ASSERT_EQ(updatedPageObjects[1]->device_matrix_, update_matrix);
}

TEST(Test, UpdateTextPageObjectTest) {
    Document doc(LoadTestDocument(kPageObject), false);
    std::shared_ptr<Page> page = doc.GetPage(0);

    // Get initial page objects.
    std::vector<PageObject*> initialPageObjects = page->GetPageObjects();

    // Check for third page object to be text object.
    ASSERT_EQ(PageObject::Type::Text, initialPageObjects[2]->GetType());

    // Check initial text object data.
    TextObject* initialTextObject = static_cast<TextObject*>(initialPageObjects[2]);

    // Check initial text.
    ASSERT_EQ(initialTextObject->text_, L"Hello World");

    // Check initial render mode.
    ASSERT_EQ(initialTextObject->render_mode_, TextObject::RenderMode::Fill);

    // Check for initial matrix.
    // Initial values are obtained from source code which generated the PDF.
    Matrix initial_matrix(1.0f, 0.0f, 0.0f, 1.0f, 0.0f, 770.0f);
    ASSERT_EQ(initialTextObject->device_matrix_, initial_matrix);

    // Check for initial fill color.
    ASSERT_EQ(initialTextObject->fill_color_, Color(0, 255, 0, 255));

    // Create Text Object.
    auto textObject = std::make_unique<TextObject>();

    // Update the text.
    std::wstring update_text = L"Hello PDF!";
    textObject->text_ = update_text;

    // Set Text Render Mode.
    textObject->render_mode_ = TextObject::RenderMode::FillStroke;

    // Update text Color.
    Color update_fill_color = Color(0, 0, 255, 255);
    textObject->fill_color_ = update_fill_color;

    // Set Matrix.
    Matrix update_matrix = {2.0f, 5.0f, -2.0f, 3.0f, -4.0f, 10.0f};
    textObject->device_matrix_ = update_matrix;

    // Update the page object.
    EXPECT_TRUE(page->UpdatePageObject(2, std::move(textObject)));

    // Get cache updated page objects
    std::vector<PageObject*> cacheUpdatedPageObjects = page->GetPageObjects();

    // Check for updated text.
    ASSERT_EQ(static_cast<TextObject*>(cacheUpdatedPageObjects[2])->text_, update_text);

    // Check for updated text render mode.
    ASSERT_EQ(static_cast<TextObject*>(cacheUpdatedPageObjects[2])->render_mode_,
              TextObject::RenderMode::FillStroke);

    // Check for updated fill Color.
    ASSERT_EQ(cacheUpdatedPageObjects[2]->fill_color_, update_fill_color);

    // Check for updated matrix
    ASSERT_EQ(cacheUpdatedPageObjects[2]->device_matrix_, update_matrix);

    // Get the updated page objects.
    std::vector<PageObject*> updatedPageObjects = page->GetPageObjects(true);

    // Check for updated text.
    ASSERT_EQ(static_cast<TextObject*>(updatedPageObjects[2])->text_, update_text);

    // Check for updated text render mode.
    ASSERT_EQ(static_cast<TextObject*>(updatedPageObjects[2])->render_mode_,
              TextObject::RenderMode::FillStroke);

    // Check for updated fill Color.
    ASSERT_EQ(updatedPageObjects[2]->fill_color_, update_fill_color);

    // Check for updated matrix
    ASSERT_EQ(updatedPageObjects[2]->device_matrix_, update_matrix);
}

TEST(Test, GetPageAnnotationsTest) {
    Document doc(LoadTestDocument(kAnnotation), false);

    std::shared_ptr<Page> page = doc.GetPage(0);
    std::vector<Annotation*> annotations = page->GetPageAnnotations();

    // Check for number of annotations
    ASSERT_EQ(1, annotations.size());

    // Check for the first Annotation to be StampAnnotation.
    ASSERT_EQ(Annotation::Type::Stamp, annotations[0]->GetType());

    StampAnnotation* stamp_annotation = static_cast<StampAnnotation*>(annotations[0]);
    std::vector<PageObject*> pageObjects = stamp_annotation->GetObjects();

    // Check for number of page objects inside stamp annotation
    ASSERT_EQ(2, pageObjects.size());

    // Check for the first PageObject to be ImageObject.
    ASSERT_EQ(PageObject::Type::Image, pageObjects[0]->GetType());
    // Check for the second PageObject to be PathObject.
    ASSERT_EQ(PageObject::Type::Path, pageObjects[1]->GetType());
}

TEST(Test, AddStampAnnotationTest) {
    Document doc(LoadTestDocument(kAnnotation), false);
    std::shared_ptr<Page> page = doc.GetPage(0);

    std::vector<Annotation*> initialAnnotations = page->GetPageAnnotations();

    // Bounds for stamp annotation
    Rectangle_f bounds = pdfClient::Rectangle_f{0, 300, 200, 0};
    // Create Stamp Annotation
    auto stampAnnotation = std::make_unique<StampAnnotation>(bounds);

    // Insert image page object
    auto imageObject = std::make_unique<ImageObject>();

    // Create FPDF Bitmap.
    imageObject->bitmap_ = ScopedFPDFBitmap(FPDFBitmap_Create(100, 100, 1));
    FPDFBitmap_FillRect(imageObject->bitmap_.get(), 0, 0, 100, 100, 0xFF000000);

    // Set Matrix.
    imageObject->device_matrix_ = {1.0f, 0, 0, 1.0f, 0, 0};

    // Add the page object.
    stampAnnotation->AddObject(std::move(imageObject));

    // Create Path Object.
    auto pathObject = std::make_unique<PathObject>();

    // Command Simple Path
    pathObject->segments_.emplace_back(PathObject::Segment::Command::Move, 0.0f, 0.0f);
    pathObject->segments_.emplace_back(PathObject::Segment::Command::Line, 100.0f, 150.0f);
    pathObject->segments_.emplace_back(PathObject::Segment::Command::Line, 150.0f, 150.0f);

    // Set Render Mode
    pathObject->render_mode_ = PathObject::RenderMode::Stroke;

    // Set PathObject Matrix.
    pathObject->device_matrix_ = {1.0f, 2.0f, 3.0f, 1.0f, 3.0f, 2.0f};

    // Add the page object.
    stampAnnotation->AddObject(std::move(pathObject));

    // Add the stamp annotation.
    ASSERT_EQ(page->AddPageAnnotation(std::move(stampAnnotation)), initialAnnotations.size());

    // Get Updated annotations
    std::vector<Annotation*> updatedAnnotations = page->GetPageAnnotations();

    // Assert that the size has increased by one.
    ASSERT_EQ(initialAnnotations.size() + 1, updatedAnnotations.size());
    // Check for the first Annotation to be StampAnnotation
    ASSERT_EQ(Annotation::Type::Stamp, updatedAnnotations[0]->GetType());
    // Check for the second Annotation to be StampAnnotation.
    ASSERT_EQ(Annotation::Type::Stamp, updatedAnnotations[1]->GetType());

    // Check for the page objects inside stamp annotation
    StampAnnotation* stamp_annotation = static_cast<StampAnnotation*>(updatedAnnotations[1]);
    std::vector<PageObject*> pageObjects = stamp_annotation->GetObjects();

    // Check for number of page objects inside stamp annotation
    ASSERT_EQ(2, pageObjects.size());

    // Check for the first PageObject to be ImageObject.
    ASSERT_EQ(PageObject::Type::Image, pageObjects[0]->GetType());
    // Check for the second PageObject to be PathObject.
    ASSERT_EQ(PageObject::Type::Path, pageObjects[1]->GetType());
}

TEST(Test, RemovePageAnnotationTest) {
    Document doc(LoadTestDocument(kAnnotation), false);

    std::shared_ptr<Page> page = doc.GetPage(0);

    std::vector<Annotation*> initialAnnotations = page->GetPageAnnotations();

    EXPECT_TRUE(initialAnnotations.size() > 0);
    // Remove an annotation
    EXPECT_TRUE(page->RemovePageAnnotation(0));
    // Get Updated annotations after removal
    std::vector<Annotation*> updatedAnnotations = page->GetPageAnnotations();

    ASSERT_EQ(initialAnnotations.size() - 1, updatedAnnotations.size());
}

TEST(Test, AddFreeTextAnnotationTest) {
    Document doc(LoadTestDocument(kAnnotation), false);
    std::shared_ptr<Page> page = doc.GetPage(0);

    std::vector<Annotation*> annotations = page->GetPageAnnotations();

    // Check for number of annotations (Pdf contains 1 Stamp Annotation)
    ASSERT_EQ(1, annotations.size());

    // Create and Add a FreeText Annotation
    Rectangle_f bounds = pdfClient::Rectangle_f{0, 300, 200, 0};
    auto freeTextAnnotation = std::make_unique<FreeTextAnnotation>(bounds);

    std::wstring textContent = L"Hello World";
    Color textColor = Color(255, 0, 0, 255);
    Color backgroundColor = Color(0, 255, 0, 255);
    freeTextAnnotation->SetTextContent(textContent);
    freeTextAnnotation->SetTextColor(textColor);
    freeTextAnnotation->SetBackgroundColor(backgroundColor);

    ASSERT_EQ(page->AddPageAnnotation(std::move(freeTextAnnotation)), annotations.size());

    annotations = page->GetPageAnnotations();
    ASSERT_EQ(2, annotations.size());

    ASSERT_EQ(Annotation::Type::Stamp, annotations[0]->GetType());
    ASSERT_EQ(Annotation::Type::FreeText, annotations[1]->GetType());
    FreeTextAnnotation* addedFreeTextAnnotation = static_cast<FreeTextAnnotation*>(annotations[1]);

    ASSERT_EQ(addedFreeTextAnnotation->GetTextContent(), textContent);
    // Assert TextColor
    ASSERT_EQ(addedFreeTextAnnotation->GetTextColor().r, textColor.r);
    ASSERT_EQ(addedFreeTextAnnotation->GetTextColor().g, textColor.g);
    ASSERT_EQ(addedFreeTextAnnotation->GetTextColor().b, textColor.b);
    ASSERT_EQ(addedFreeTextAnnotation->GetTextColor().a, textColor.a);

    // Assert BackGround Color
    ASSERT_EQ(addedFreeTextAnnotation->GetBackgroundColor().r, backgroundColor.r);
    ASSERT_EQ(addedFreeTextAnnotation->GetBackgroundColor().g, backgroundColor.g);
    ASSERT_EQ(addedFreeTextAnnotation->GetBackgroundColor().b, backgroundColor.b);
    ASSERT_EQ(addedFreeTextAnnotation->GetBackgroundColor().a, backgroundColor.a);
}

TEST(Test, UpdateFreeTextAnnotationTest) {
    Document doc(LoadTestDocument(kAnnotation), false);
    std::shared_ptr<Page> page = doc.GetPage(0);
    std::vector<Annotation*> annotations = page->GetPageAnnotations();

    // Create and Add a FreeText Annotation
    Rectangle_f bounds = pdfClient::Rectangle_f{0, 300, 200, 0};
    auto freeTextAnnotation = std::make_unique<FreeTextAnnotation>(bounds);

    std::wstring textContent = L"Hello World";
    Color textColor = Color(255, 0, 0, 255);
    Color backgroundColor = Color(0, 255, 0, 255);
    freeTextAnnotation->SetTextContent(textContent);
    freeTextAnnotation->SetTextColor(textColor);
    freeTextAnnotation->SetBackgroundColor(backgroundColor);

    ASSERT_EQ(page->AddPageAnnotation(std::move(freeTextAnnotation)), annotations.size());

    freeTextAnnotation = std::make_unique<FreeTextAnnotation>(bounds);
    std::wstring newTextContent = L"Bye World";
    Color newTextColor = Color(0, 0, 255, 255);
    Color newBackgroundColor = Color(255, 255, 255, 255);
    freeTextAnnotation->SetTextContent(newTextContent);
    freeTextAnnotation->SetTextColor(newTextColor);
    freeTextAnnotation->SetBackgroundColor(newBackgroundColor);

    page->UpdatePageAnnotation(1, std::move(freeTextAnnotation));

    annotations = page->GetPageAnnotations();
    FreeTextAnnotation* updatedAnnotation = static_cast<FreeTextAnnotation*>(annotations[1]);

    ASSERT_EQ(updatedAnnotation->GetTextContent(), newTextContent);
    // Assert Updated TextColor
    ASSERT_EQ(updatedAnnotation->GetTextColor().r, newTextColor.r);
    ASSERT_EQ(updatedAnnotation->GetTextColor().g, newTextColor.g);
    ASSERT_EQ(updatedAnnotation->GetTextColor().b, newTextColor.b);
    ASSERT_EQ(updatedAnnotation->GetTextColor().a, newTextColor.a);

    // Assert Updated BackGround Color
    ASSERT_EQ(updatedAnnotation->GetBackgroundColor().r, newBackgroundColor.r);
    ASSERT_EQ(updatedAnnotation->GetBackgroundColor().g, newBackgroundColor.g);
    ASSERT_EQ(updatedAnnotation->GetBackgroundColor().b, newBackgroundColor.b);
    ASSERT_EQ(updatedAnnotation->GetBackgroundColor().a, newBackgroundColor.a);
}

TEST(Test, SetRotation_Clockwise90) {
    Document doc(LoadTestDocument(kIncreasingDimPDF), false);

    std::shared_ptr<Page> page = doc.GetPage(0);
    EXPECT_EQ(page->GetRotation(), Rotation::None);

    int initial_width = page->Width();
    int initial_height = page->Height();

    page->SetRotation(Rotation::Clockwise_90);
    EXPECT_EQ(page->GetRotation(), Rotation::Clockwise_90);
    EXPECT_EQ(page->Width(), initial_height);
    EXPECT_EQ(page->Height(), initial_width);
}

TEST(Test, SetRotation_Clockwise180) {
    Document doc(LoadTestDocument(kIncreasingDimPDF), false);

    std::shared_ptr<Page> page = doc.GetPage(0);
    EXPECT_EQ(page->GetRotation(), Rotation::None);

    int initial_width = page->Width();
    int initial_height = page->Height();

    page->SetRotation(Rotation::Clockwise_180);
    EXPECT_EQ(page->GetRotation(), Rotation::Clockwise_180);
    EXPECT_EQ(page->Width(), initial_width);
    EXPECT_EQ(page->Height(), initial_height);
}

TEST(Test, SetRotation_AntiClockwise90) {
    Document doc(LoadTestDocument(kIncreasingDimPDF), false);

    std::shared_ptr<Page> page = doc.GetPage(0);
    EXPECT_EQ(page->GetRotation(), Rotation::None);

    int initial_width = page->Width();
    int initial_height = page->Height();

    page->SetRotation(Rotation::AntiClockwise_90);
    EXPECT_EQ(page->GetRotation(), Rotation::AntiClockwise_90);
    EXPECT_EQ(page->Width(), initial_height);
    EXPECT_EQ(page->Height(), initial_width);
}

TEST(Test, SetRotation_None) {
    Document doc(LoadTestDocument(kIncreasingDimPDF), false);

    std::shared_ptr<Page> page = doc.GetPage(0);
    EXPECT_EQ(page->GetRotation(), Rotation::None);

    int initial_width = page->Width();
    int initial_height = page->Height();

    page->SetRotation(Rotation::Clockwise_90);
    page->SetRotation(Rotation::None);

    EXPECT_EQ(page->GetRotation(), Rotation::None);
    EXPECT_EQ(page->Width(), initial_width);
    EXPECT_EQ(page->Height(), initial_height);
}

TEST(Test, SetRotation_InvalidValue) {
    Document doc(LoadTestDocument(kIncreasingDimPDF), false);

    std::shared_ptr<Page> page = doc.GetPage(0);
    EXPECT_EQ(page->GetRotation(), Rotation::None);

    // Set a valid rotation first
    page->SetRotation(Rotation::Clockwise_90);
    EXPECT_EQ(page->GetRotation(), Rotation::Clockwise_90);

    // Attempt to set an invalid rotation
    page->SetRotation(static_cast<Rotation>(4));

    // The rotation should remain unchanged.
    EXPECT_EQ(page->GetRotation(), Rotation::Clockwise_90);
}

/*
 * Verifies that the page can be rendered successfully for display.
 * This test ensures that the Render method does not crash and processes
 * the bitmap correctly by verifying that the rendered bitmap contains
 * non-background pixels.
 */
TEST(Test, RenderPageForDisplayTest) {
    Document doc(LoadTestDocument(kSekretNoPassword), false);
    std::shared_ptr<Page> page = doc.GetPage(0);

    int width = page->Width();
    int height = page->Height();

    // Create a bitmap to render the page into
    ScopedFPDFBitmap bitmap(FPDFBitmap_Create(width, height, 0));
    ASSERT_NE(nullptr, bitmap.get());

    // Fill with white background
    FPDFBitmap_FillRect(bitmap.get(), 0, 0, width, height, 0xFFFFFFFF);

    FS_MATRIX transform = {1.0f, 0.0f, 0.0f, 1.0f, 0.0f, 0.0f};

    // Render the page for display (render_mode = 1)
    page->Render(bitmap.get(), transform, 0, 0, width, height, 1, 0, false, 0);

    // Verify that the bitmap was modified by checking if any pixel is not white
    uint8_t* buffer = static_cast<uint8_t*>(FPDFBitmap_GetBuffer(bitmap.get()));
    int stride = FPDFBitmap_GetStride(bitmap.get());
    bool has_non_white_pixel = false;
    for (int y = 0; y < height; ++y) {
        uint32_t* row = reinterpret_cast<uint32_t*>(buffer + y * stride);
        for (int x = 0; x < width; ++x) {
            if (row[x] != 0xFFFFFFFF) {
                has_non_white_pixel = true;
                break;
            }
        }
        if (has_non_white_pixel) break;
    }
    EXPECT_TRUE(has_non_white_pixel);
}

/*
 * Verifies that the page can be rendered successfully for print.
 * This test ensures that the Render method handles the print render mode
 * without errors and modifies the bitmap.
 */
TEST(Test, RenderPageForPrintTest) {
    Document doc(LoadTestDocument(kSekretNoPassword), false);
    std::shared_ptr<Page> page = doc.GetPage(0);

    int width = page->Width();
    int height = page->Height();

    // Create a bitmap to render the page into
    ScopedFPDFBitmap bitmap(FPDFBitmap_Create(width, height, 0));
    ASSERT_NE(nullptr, bitmap.get());

    // Fill with white background
    FPDFBitmap_FillRect(bitmap.get(), 0, 0, width, height, 0xFFFFFFFF);

    FS_MATRIX transform = {1.0f, 0.0f, 0.0f, 1.0f, 0.0f, 0.0f};

    // Render the page for print (render_mode = 2)
    page->Render(bitmap.get(), transform, 0, 0, width, height, 2, 0, false, 0);

    // Verify that the bitmap was modified by checking if any pixel is not white
    uint8_t* buffer = static_cast<uint8_t*>(FPDFBitmap_GetBuffer(bitmap.get()));
    int stride = FPDFBitmap_GetStride(bitmap.get());
    bool has_non_white_pixel = false;
    for (int y = 0; y < height; ++y) {
        uint32_t* row = reinterpret_cast<uint32_t*>(buffer + y * stride);
        for (int x = 0; x < width; ++x) {
            if (row[x] != 0xFFFFFFFF) {
                has_non_white_pixel = true;
                break;
            }
        }
        if (has_non_white_pixel) break;
    }
    EXPECT_TRUE(has_non_white_pixel);
}

/*
 * Verifies that the page can be rendered successfully with form fields enabled.
 * This test ensures that the Render method correctly processes the render_form_fields flag
 * and modifies the bitmap.
 */
TEST(Test, RenderPageWithFormFieldsTest) {
    Document doc(LoadTestDocument(kSekretNoPassword), false);
    std::shared_ptr<Page> page = doc.GetPage(0);

    int width = page->Width();
    int height = page->Height();

    // Create a bitmap to render the page into
    ScopedFPDFBitmap bitmap(FPDFBitmap_Create(width, height, 0));
    ASSERT_NE(nullptr, bitmap.get());

    // Fill with white background
    FPDFBitmap_FillRect(bitmap.get(), 0, 0, width, height, 0xFFFFFFFF);

    FS_MATRIX transform = {1.0f, 0.0f, 0.0f, 1.0f, 0.0f, 0.0f};

    // Render the page with form fields (render_form_fields = true)
    page->Render(bitmap.get(), transform, 0, 0, width, height, 1, 0, true, 0);

    // Verify that the bitmap was modified by checking if any pixel is not white
    uint8_t* buffer = static_cast<uint8_t*>(FPDFBitmap_GetBuffer(bitmap.get()));
    int stride = FPDFBitmap_GetStride(bitmap.get());
    bool has_non_white_pixel = false;
    for (int y = 0; y < height; ++y) {
        uint32_t* row = reinterpret_cast<uint32_t*>(buffer + y * stride);
        for (int x = 0; x < width; ++x) {
            if (row[x] != 0xFFFFFFFF) {
                has_non_white_pixel = true;
                break;
            }
        }
        if (has_non_white_pixel) break;
    }
    EXPECT_TRUE(has_non_white_pixel);
}

/*
 * Verifies that GetGotoLinks executes correctly on a valid document page,
 * retrieving destination links with non-negative coordinates and page indices.
 * This tests the updated coordinate transformation using destination page dimensions.
 */
TEST(Test, GetGotoLinksTest) {
    Document doc(LoadTestDocument(kGotoLinkFile), false);
    std::shared_ptr<Page> page = doc.GetPage(0);
    ASSERT_NE(nullptr, page);

    std::vector<GotoLink> links = page->GetGotoLinks();

    // There are 6 GotoLinks in the test PDF, but only 2 are parsed and valid:
    // 1. Valid coordinates (x=20, y=400 PDF -> x=20, y=100 device)
    // 2. Invalid page index (999) -> ignored
    // 3. Out of bounds coordinates (x=-100, y=600 PDF -> x=-100, y=-100 device) -> ignored
    // 4. Missing x and y (/Fit) -> FPDFDest_GetLocationInPage returns false -> ignored
    // 5. Missing x and y but has zoom (/XYZ null null 2.5) -> defaults to 0,0 device, zoom=2.5
    // 6. Non-existent named destination -> ignored
    ASSERT_EQ(2, links.size());

    // First valid link (Valid coordinates)
    EXPECT_EQ(1, links[0].dest.page_number);
    EXPECT_EQ(20, links[0].dest.x);
    EXPECT_EQ(100, links[0].dest.y);
    EXPECT_EQ(0, links[0].dest.zoom);

    // Second valid link (Missing x and y, has zoom - /XYZ null null 2.5)
    EXPECT_EQ(1, links[1].dest.page_number);
    EXPECT_EQ(0, links[1].dest.x);
    EXPECT_EQ(0, links[1].dest.y);
    EXPECT_EQ(2.5, links[1].dest.zoom);
}

TEST(Test, ApplyPageTransformOverloadTest) {
    Document doc(LoadTestDocument(kSekretNoPassword), false);
    std::shared_ptr<Page> page = doc.GetPage(0);
    ASSERT_NE(nullptr, page);

    int width = page->Width();
    int height = page->Height();  // 792 for this document

    pdfClient::Point_d input{100.0, 200.0};

    // Applying the new overload
    pdfClient::Point_i output =
            page->ApplyPageTransform(static_cast<FPDF_PAGE>(page->Get()), width, height, input);

    // Expecting y to be flipped according to the page height
    EXPECT_EQ(100, output.x);
    EXPECT_EQ(height - 200, output.y);  // 792 - 200 = 592
}

}  // namespace